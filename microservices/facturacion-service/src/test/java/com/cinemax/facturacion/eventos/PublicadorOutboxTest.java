package com.cinemax.facturacion.eventos;

import com.cinemax.common.eventos.Ventas;
import com.cinemax.facturacion.model.entity.EventoOutbox;
import com.cinemax.facturacion.model.entity.EventoOutbox.Estado;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.net.ConnectException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class PublicadorOutboxTest {

    private static final Instant AHORA = Instant.parse("2026-12-08T20:00:00Z");
    private static final int MAX_INTENTOS = 4;

    private final RabbitTemplate rabbit = mock(RabbitTemplate.class);
    private final PublicadorOutbox publicador = new PublicadorOutbox(null, rabbit, null,
            Clock.fixed(AHORA, ZoneOffset.UTC), 50, MAX_INTENTOS, Duration.ofMinutes(5), Duration.ofMillis(200));

    @Test
    void publica_con_confirmacion_y_marca_el_evento() {
        confirmar(true);
        EventoOutbox evento = pendiente(0);

        publicador.publicar(evento);

        ArgumentCaptor<Message> mensaje = ArgumentCaptor.forClass(Message.class);
        verify(rabbit).send(eq(Ventas.EXCHANGE), eq(Ventas.CLAVE_CONFIRMADA), mensaje.capture(),
                any(CorrelationData.class));
        assertEquals(evento.getIdEvento().toString(), mensaje.getValue().getMessageProperties().getMessageId());
        assertEquals(Ventas.TIPO_CONFIRMADA, mensaje.getValue().getMessageProperties().getType());
        assertEquals(MessageDeliveryMode.PERSISTENT, mensaje.getValue().getMessageProperties().getDeliveryMode());
        assertEquals(evento.getCarga(), new String(mensaje.getValue().getBody(), StandardCharsets.UTF_8));
        assertEquals(Estado.PUBLICADO, evento.getEstado());
        assertEquals(AHORA, evento.getPublicadoEn());
        assertEquals(1, evento.getIntentos());
    }

    @Test
    void si_rabbitmq_no_responde_espera_y_reintenta_despues() {
        doThrow(new AmqpConnectException(new ConnectException("Connection refused")))
                .when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        EventoOutbox evento = pendiente(2);

        publicador.publicar(evento);

        assertEquals(Estado.PENDIENTE, evento.getEstado());
        assertEquals(3, evento.getIntentos());
        assertEquals(AHORA.plusSeconds(4), evento.getProximoIntento());
        assertNull(evento.getPublicadoEn());
        assertTrue(evento.getUltimoError().contains("Connection refused"));
    }

    @Test
    void un_rechazo_del_broker_cuenta_como_falla() {
        confirmar(false);
        EventoOutbox evento = pendiente(0);

        publicador.publicar(evento);

        assertEquals(Estado.PENDIENTE, evento.getEstado());
        assertEquals(AHORA.plusSeconds(1), evento.getProximoIntento());
        assertNotNull(evento.getUltimoError());
    }

    @Test
    void si_no_llega_la_confirmacion_cuenta_como_falla() {
        // send() no completa la confirmación: se agota la espera.
        EventoOutbox evento = pendiente(0);

        publicador.publicar(evento);

        assertEquals(Estado.PENDIENTE, evento.getEstado());
        assertTrue(evento.getUltimoError().startsWith("TimeoutException"));
    }

    @Test
    void al_llegar_al_tope_queda_fallido_y_no_se_reprograma() {
        doThrow(new AmqpConnectException(new ConnectException("Connection refused")))
                .when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        EventoOutbox evento = pendiente(MAX_INTENTOS - 1);
        Instant turno = evento.getProximoIntento();

        publicador.publicar(evento);

        assertEquals(Estado.FALLIDO, evento.getEstado());
        assertEquals(MAX_INTENTOS, evento.getIntentos());
        assertEquals(turno, evento.getProximoIntento());
    }

    @Test
    void la_espera_se_duplica_hasta_la_maxima() {
        Duration maxima = Duration.ofMinutes(5);
        assertEquals(Duration.ofSeconds(1), PublicadorOutbox.espera(1, maxima));
        assertEquals(Duration.ofSeconds(2), PublicadorOutbox.espera(2, maxima));
        assertEquals(Duration.ofSeconds(4), PublicadorOutbox.espera(3, maxima));
        assertEquals(Duration.ofSeconds(256), PublicadorOutbox.espera(9, maxima));
        assertEquals(maxima, PublicadorOutbox.espera(10, maxima));
        assertEquals(maxima, PublicadorOutbox.espera(1000, maxima));
    }

    private void confirmar(boolean ack) {
        doAnswer(invocacion -> {
            CorrelationData confirmacion = invocacion.getArgument(3);
            confirmacion.getFuture().complete(new CorrelationData.Confirm(ack, ack ? null : "nack"));
            return null;
        }).when(rabbit).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
    }

    private static EventoOutbox pendiente(int intentos) {
        return EventoOutbox.builder()
                .idEvento(UUID.randomUUID())
                .tipo(Ventas.TIPO_CONFIRMADA)
                .claveEnrutamiento(Ventas.CLAVE_CONFIRMADA)
                .idCompra(UUID.randomUUID())
                .carga("{\"version\":1}")
                .estado(Estado.PENDIENTE)
                .creadoEn(AHORA.minusSeconds(30))
                .proximoIntento(AHORA.minusSeconds(1))
                .intentos(intentos)
                .build();
    }
}
