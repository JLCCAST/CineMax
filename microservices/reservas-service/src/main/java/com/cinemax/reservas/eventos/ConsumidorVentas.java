package com.cinemax.reservas.eventos;

import com.cinemax.common.eventos.VentaAnulada;
import com.cinemax.common.eventos.VentaConfirmada;
import com.cinemax.reservas.service.Retenciones;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * VentaConfirmada marca las butacas como vendidas; VentaAnulada libera las que
 * esa compra tenía apartadas. Los dos son idempotentes (ver los scripts Lua).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConsumidorVentas {

    private final Retenciones retenciones;

    @RabbitListener(queues = EventosConfig.COLA_CONFIRMADAS)
    public void ventaConfirmada(VentaConfirmada venta) {
        if (venta == null || venta.idCompra() == null) {
            throw new AmqpRejectAndDontRequeueException("VentaConfirmada sin idCompra.");
        }
        if (venta.funcion() == null || venta.butacas() == null || venta.butacas().isEmpty()) {
            return;  // pedido solo de confitería
        }
        List<Integer> butacas = venta.butacas().stream().map(VentaConfirmada.Butaca::idSeat).toList();
        long nuevas = retenciones.vender(venta.funcion().idShowtime(), butacas, String.valueOf(venta.email()));
        log.info("Compra {}: {} butacas vendidas en la función {} ({} nuevas).", venta.idCompra(), butacas.size(),
                venta.funcion().idShowtime(), nuevas);
    }

    @RabbitListener(queues = EventosConfig.COLA_ANULADAS)
    public void ventaAnulada(VentaAnulada anulada) {
        if (anulada == null || anulada.idCompra() == null) {
            throw new AmqpRejectAndDontRequeueException("VentaAnulada sin idCompra.");
        }
        if (anulada.idShowtime() == null || anulada.idSeats() == null || anulada.idSeats().isEmpty()) {
            return;
        }
        List<Integer> liberadas = retenciones.anular(anulada.idShowtime(), anulada.idSeats(),
                String.valueOf(anulada.email()), anulada.idCompra());
        log.info("Compra {} anulada: {} butacas liberadas en la función {}.", anulada.idCompra(), liberadas.size(),
                anulada.idShowtime());
    }
}
