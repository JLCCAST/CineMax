package com.cinemax.notificaciones.eventos;

import com.cinemax.common.eventos.VentaConfirmada;
import com.cinemax.notificaciones.VentasDeEjemplo;
import com.cinemax.notificaciones.bandeja.BandejaDeCorreos;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ConsumidorVentasTest {

    private final BandejaDeCorreos bandeja = mock(BandejaDeCorreos.class);
    private final ConsumidorVentas consumidor = new ConsumidorVentas(bandeja);

    @Test
    void cada_venta_confirmada_va_a_la_bandeja() {
        VentaConfirmada venta = VentasDeEjemplo.conFuncion();
        when(bandeja.registrar(venta)).thenReturn(true);

        consumidor.ventaConfirmada(venta);

        verify(bandeja).registrar(venta);
    }

    @Test
    void un_duplicado_se_confirma_sin_error() {
        VentaConfirmada venta = VentasDeEjemplo.soloConfiteria();
        when(bandeja.registrar(venta)).thenReturn(false);

        assertDoesNotThrow(() -> consumidor.ventaConfirmada(venta));
    }

    @Test
    void un_evento_sin_compra_o_sin_correo_va_a_la_dlq() {
        VentaConfirmada v = VentasDeEjemplo.conFuncion();
        VentaConfirmada sinCompra = new VentaConfirmada(1, v.idEvento(), v.ocurridoEn(), null, v.idTransaction(),
                v.idUser(), v.email(), v.nombre(), v.qrCodeData(), v.funcion(), v.idVenue(), v.venueName(),
                v.butacas(), v.snacks(), v.subtotal(), v.descuento(), v.total(), v.promocion(), v.metodoPago());
        VentaConfirmada sinCorreo = new VentaConfirmada(1, v.idEvento(), v.ocurridoEn(), v.idCompra(),
                v.idTransaction(), v.idUser(), " ", v.nombre(), v.qrCodeData(), v.funcion(), v.idVenue(),
                v.venueName(), v.butacas(), v.snacks(), v.subtotal(), v.descuento(), v.total(), v.promocion(),
                v.metodoPago());

        assertThrows(AmqpRejectAndDontRequeueException.class, () -> consumidor.ventaConfirmada(sinCompra));
        assertThrows(AmqpRejectAndDontRequeueException.class, () -> consumidor.ventaConfirmada(sinCorreo));
        verifyNoInteractions(bandeja);
    }
}
