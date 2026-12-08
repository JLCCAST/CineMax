package com.cinemax.cartelera.eventos;

import com.cinemax.cartelera.service.ShowtimeService;
import com.cinemax.cartelera.service.ShowtimeService.ResultadoVenta;
import com.cinemax.common.eventos.VentaConfirmada;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConsumidorVentasTest {

    private static final String FUNCION = "6af5d5629ff5600932abb583";

    private final ShowtimeService funciones = mock(ShowtimeService.class);
    private final ConsumidorVentas consumidor = new ConsumidorVentas(funciones);

    @Test
    void suma_las_butacas_de_la_venta_a_su_funcion() {
        VentaConfirmada venta = venta(UUID.randomUUID(), conFuncion(), 2);
        when(funciones.sumarVenta(FUNCION, venta.idCompra().toString(), 2)).thenReturn(ResultadoVenta.SUMADA);

        consumidor.ventaConfirmada(venta);

        verify(funciones).sumarVenta(FUNCION, venta.idCompra().toString(), 2);
    }

    @Test
    void un_duplicado_no_falla() {
        VentaConfirmada venta = venta(UUID.randomUUID(), conFuncion(), 1);
        when(funciones.sumarVenta(anyString(), anyString(), anyInt())).thenReturn(ResultadoVenta.REPETIDA);

        consumidor.ventaConfirmada(venta);

        verify(funciones).sumarVenta(FUNCION, venta.idCompra().toString(), 1);
    }

    @Test
    void un_pedido_solo_de_confiteria_no_toca_ninguna_funcion() {
        consumidor.ventaConfirmada(venta(UUID.randomUUID(), null, 0));
        verifyNoInteractions(funciones);
    }

    @Test
    void una_venta_sin_id_de_compra_va_a_la_dlq() {
        assertThrows(AmqpRejectAndDontRequeueException.class,
                () -> consumidor.ventaConfirmada(venta(null, conFuncion(), 1)));
        verifyNoInteractions(funciones);
    }

    @Test
    void una_funcion_que_no_existe_va_a_la_dlq_sin_reintentar() {
        VentaConfirmada venta = venta(UUID.randomUUID(), conFuncion(), 1);
        when(funciones.sumarVenta(anyString(), anyString(), anyInt()))
                .thenThrow(new NoSuchElementException("Función no encontrada"));

        assertThrows(AmqpRejectAndDontRequeueException.class, () -> consumidor.ventaConfirmada(venta));
    }

    private static VentaConfirmada.Funcion conFuncion() {
        return new VentaConfirmada.Funcion(FUNCION, "Película", LocalDate.of(2026, 12, 20), LocalTime.of(19, 30), "Sala 1");
    }

    private static VentaConfirmada venta(UUID idCompra, VentaConfirmada.Funcion funcion, int butacas) {
        List<VentaConfirmada.Butaca> entradas = java.util.stream.IntStream.range(0, butacas)
                .mapToObj(i -> new VentaConfirmada.Butaca(100 + i, "H" + (i + 1), "ADULTO"))
                .toList();
        return new VentaConfirmada(1, UUID.randomUUID(), Instant.now(), idCompra, 10, 5, "cliente@cinemax.test",
                "Cliente", "TXN-ABC", funcion, 1, "Sede", entradas, List.of(), new BigDecimal("30.00"),
                BigDecimal.ZERO, new BigDecimal("30.00"), null, "TARJETA");
    }
}
