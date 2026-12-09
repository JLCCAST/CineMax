package com.cinemax.reservas;

import com.cinemax.common.eventos.VentaAnulada;
import com.cinemax.common.eventos.VentaConfirmada;
import com.cinemax.reservas.eventos.ConsumidorVentas;
import com.cinemax.reservas.service.Retenciones;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class ConsumidorVentasTest {

    private static final String FUNCION = "6b1898aeb8a61cdeb6d352e8";
    private static final String CLIENTE = "cliente@cinemax.test";

    private final Retenciones retenciones = mock(Retenciones.class);
    private final ConsumidorVentas consumidor = new ConsumidorVentas(retenciones);

    @Test
    void una_venta_confirmada_marca_sus_butacas_como_vendidas() {
        consumidor.ventaConfirmada(confirmada(UUID.randomUUID(), true));
        verify(retenciones).vender(FUNCION, List.of(41, 42), CLIENTE);
    }

    @Test
    void un_pedido_solo_de_confiteria_no_toca_butacas() {
        consumidor.ventaConfirmada(confirmada(UUID.randomUUID(), false));
        verifyNoInteractions(retenciones);
    }

    @Test
    void una_venta_anulada_libera_lo_que_tenia_esa_compra() {
        UUID compra = UUID.randomUUID();
        consumidor.ventaAnulada(new VentaAnulada(1, UUID.randomUUID(), Instant.now(), compra, 7, CLIENTE, FUNCION,
                List.of(41), 409, "No hay stock suficiente."));
        verify(retenciones).anular(FUNCION, List.of(41), CLIENTE, compra);
    }

    @Test
    void un_evento_sin_id_de_compra_va_a_la_dlq() {
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> consumidor.ventaConfirmada(confirmada(null, true)));
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> consumidor.ventaAnulada(
                new VentaAnulada(1, UUID.randomUUID(), Instant.now(), null, 7, CLIENTE, FUNCION, List.of(41), 409, "x")));
        verifyNoInteractions(retenciones);
    }

    private static VentaConfirmada confirmada(UUID idCompra, boolean conFuncion) {
        VentaConfirmada.Funcion funcion = conFuncion
                ? new VentaConfirmada.Funcion(FUNCION, "Película", LocalDate.of(2026, 12, 20), LocalTime.of(19, 0), "Sala 1")
                : null;
        List<VentaConfirmada.Butaca> butacas = conFuncion
                ? List.of(new VentaConfirmada.Butaca(41, "D1", "ADULTO"), new VentaConfirmada.Butaca(42, "D2", "ADULTO"))
                : List.of();
        return new VentaConfirmada(1, UUID.randomUUID(), Instant.now(), idCompra, 10, 7, CLIENTE, "Cliente", "TXN-1",
                funcion, 1, "Sede", butacas, List.of(), BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.TEN, null, "YAPE");
    }
}
