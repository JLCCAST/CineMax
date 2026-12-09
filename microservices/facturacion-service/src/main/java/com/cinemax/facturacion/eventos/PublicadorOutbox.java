package com.cinemax.facturacion.eventos;

import com.cinemax.common.eventos.Ventas;
import com.cinemax.facturacion.model.entity.EventoOutbox;
import com.cinemax.facturacion.repository.EventoOutboxRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.TimeUnit;

/**
 * Manda a RabbitMQ los eventos pendientes de la tabla outbox.
 *
 * <p>Un evento queda publicado solo cuando RabbitMQ confirma que lo recibió. Si
 * falla, se vuelve a intentar con una espera que se duplica (1 s, 2 s, 4 s...,
 * hasta {@code espera-maxima}). Al llegar a {@code max-intentos} el evento pasa
 * a FALLIDO y queda en el log: ya no se reintenta solo.
 *
 * <p>La entrega es "al menos una vez": si facturación se cae entre la
 * confirmación y el UPDATE, el evento sale de nuevo. Por eso los consumidores
 * descartan duplicados con {@code idCompra}.
 */
@Slf4j
@Component
public class PublicadorOutbox {

    private final EventoOutboxRepository outbox;
    private final RabbitTemplate rabbit;
    private final TransactionTemplate transaccion;
    private final Clock reloj;
    private final int lote;
    private final int maxIntentos;
    private final Duration esperaMaxima;
    private final Duration esperaConfirmacion;

    public PublicadorOutbox(EventoOutboxRepository outbox, RabbitTemplate rabbit, TransactionTemplate transaccion,
                            Clock reloj,
                            @Value("${cinemax.outbox.lote:50}") int lote,
                            @Value("${cinemax.outbox.max-intentos:10}") int maxIntentos,
                            @Value("${cinemax.outbox.espera-maxima:PT5M}") Duration esperaMaxima,
                            @Value("${cinemax.outbox.espera-confirmacion:PT5S}") Duration esperaConfirmacion) {
        this.outbox = outbox;
        this.rabbit = rabbit;
        this.transaccion = transaccion;
        this.reloj = reloj;
        this.lote = lote;
        this.maxIntentos = maxIntentos;
        this.esperaMaxima = esperaMaxima;
        this.esperaConfirmacion = esperaConfirmacion;
    }

    @Scheduled(fixedDelayString = "${cinemax.outbox.intervalo:PT0.5S}")
    public void publicarPendientes() {
        transaccion.executeWithoutResult(estado ->
                outbox.tomarPendientes(Instant.now(reloj), lote).forEach(this::publicar));
    }

    void publicar(EventoOutbox evento) {
        evento.setIntentos(evento.getIntentos() + 1);
        try {
            enviar(evento);
            evento.setEstado(EventoOutbox.Estado.PUBLICADO);
            evento.setPublicadoEn(Instant.now(reloj));
            evento.setUltimoError(null);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            registrarFalla(evento, e);
        }
    }

    private void enviar(EventoOutbox evento) throws Exception {
        Message mensaje = MessageBuilder.withBody(evento.getCarga().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setMessageId(evento.getIdEvento().toString())
                .setType(evento.getTipo())
                .setTimestamp(Date.from(evento.getCreadoEn()))
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();
        CorrelationData confirmacion = new CorrelationData(evento.getIdEvento().toString());
        rabbit.send(Ventas.EXCHANGE, evento.getClaveEnrutamiento(), mensaje, confirmacion);
        CorrelationData.Confirm respuesta = confirmacion.getFuture()
                .get(esperaConfirmacion.toMillis(), TimeUnit.MILLISECONDS);
        if (!respuesta.isAck()) {
            throw new IllegalStateException("RabbitMQ rechazó el mensaje: " + respuesta.getReason());
        }
    }

    private void registrarFalla(EventoOutbox evento, Exception e) {
        String error = e.getClass().getSimpleName() + ": " + e.getMessage();
        evento.setUltimoError(error.length() > 500 ? error.substring(0, 500) : error);
        if (evento.getIntentos() >= maxIntentos) {
            evento.setEstado(EventoOutbox.Estado.FALLIDO);
            log.error("Evento {} {} de la compra {} marcado como FALLIDO tras {} intentos. Último error: {}",
                    evento.getTipo(), evento.getIdEvento(), evento.getIdCompra(), evento.getIntentos(), error);
            return;
        }
        Duration espera = espera(evento.getIntentos(), esperaMaxima);
        evento.setProximoIntento(Instant.now(reloj).plus(espera));
        log.warn("No se pudo publicar el evento {} {} (intento {} de {}); se reintenta en {} s. {}",
                evento.getTipo(), evento.getIdEvento(), evento.getIntentos(), maxIntentos, espera.toSeconds(), error);
    }

    // 1 s tras el primer intento fallido, luego 2 s, 4 s, 8 s... sin pasar de la máxima.
    static Duration espera(int intentos, Duration maxima) {
        int exponente = Math.min(Math.max(intentos - 1, 0), 20);
        Duration espera = Duration.ofSeconds(1L << exponente);
        return espera.compareTo(maxima) > 0 ? maxima : espera;
    }
}
