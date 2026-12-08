package com.cinemax.facturacion.eventos;

import com.cinemax.common.eventos.VentaAnulada;
import com.cinemax.common.eventos.VentaConfirmada;
import com.cinemax.common.eventos.Ventas;
import com.cinemax.facturacion.model.entity.EventoOutbox;
import com.cinemax.facturacion.repository.EventoOutboxRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Guarda los eventos de venta en la tabla outbox. PublicadorOutbox los manda
 * después a RabbitMQ.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RegistroDeEventos {

    private final EventoOutboxRepository outbox;
    private final ObjectMapper json;

    // MANDATORY: el evento se guarda en la misma transacción que la venta; si la
    // venta se deshace, el evento también.
    @Transactional(propagation = Propagation.MANDATORY)
    public void ventaConfirmada(VentaConfirmada evento) {
        guardar(evento.idEvento(), Ventas.TIPO_CONFIRMADA, Ventas.CLAVE_CONFIRMADA, evento.idCompra(),
                evento.ocurridoEn(), evento);
    }

    // Se llama cuando la venta ya se deshizo, así que va en una transacción
    // propia. Si tampoco se puede guardar (la base no responde), queda en el log:
    // lo que el evento iba a liberar vence solo.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void ventaAnulada(VentaAnulada evento) {
        guardar(evento.idEvento(), Ventas.TIPO_ANULADA, Ventas.CLAVE_ANULADA, evento.idCompra(),
                evento.ocurridoEn(), evento);
        log.info("Compra {} anulada ({} {}): se publicará VentaAnulada.",
                evento.idCompra(), evento.codigo(), evento.motivo());
    }

    private void guardar(UUID idEvento, String tipo, String clave, UUID idCompra, Instant ocurridoEn, Object evento) {
        outbox.save(EventoOutbox.builder()
                .idEvento(idEvento)
                .tipo(tipo)
                .claveEnrutamiento(clave)
                .idCompra(idCompra)
                .carga(aJson(evento))
                .estado(EventoOutbox.Estado.PENDIENTE)
                .creadoEn(ocurridoEn)
                .proximoIntento(ocurridoEn)
                .intentos(0)
                .build());
    }

    private String aJson(Object evento) {
        try {
            return json.writeValueAsString(evento);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo convertir el evento a JSON.", e);
        }
    }
}
