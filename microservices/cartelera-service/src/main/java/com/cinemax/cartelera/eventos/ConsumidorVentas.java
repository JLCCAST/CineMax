package com.cinemax.cartelera.eventos;

import com.cinemax.cartelera.service.ShowtimeService;
import com.cinemax.cartelera.service.ShowtimeService.ResultadoVenta;
import com.cinemax.common.eventos.VentaConfirmada;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

import java.util.NoSuchElementException;

/**
 * Suma a cada función las butacas de las ventas confirmadas. Es idempotente:
 * una venta repetida (el outbox entrega al menos una vez) no vuelve a sumar.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConsumidorVentas {

    private final ShowtimeService showtimeService;

    @RabbitListener(queues = EventosConfig.COLA)
    public void ventaConfirmada(VentaConfirmada venta) {
        if (venta == null || venta.idCompra() == null) {
            throw new AmqpRejectAndDontRequeueException("VentaConfirmada sin idCompra.");
        }
        if (venta.funcion() == null || venta.butacas() == null || venta.butacas().isEmpty()) {
            log.debug("Compra {} sin entradas: no cambia ninguna función.", venta.idCompra());
            return;
        }
        String idShowtime = venta.funcion().idShowtime();
        try {
            ResultadoVenta resultado = showtimeService.sumarVenta(idShowtime, venta.idCompra().toString(),
                    venta.butacas().size());
            if (resultado == ResultadoVenta.REPETIDA) {
                log.info("Compra {} ya sumada a la función {}: se descarta el duplicado.", venta.idCompra(), idShowtime);
            } else {
                log.info("Compra {}: {} butacas vendidas en la función {}.", venta.idCompra(),
                        venta.butacas().size(), idShowtime);
            }
        } catch (NoSuchElementException e) {
            // Reintentar no la va a hacer aparecer: directo a la DLQ.
            throw new AmqpRejectAndDontRequeueException(e.getMessage(), e);
        }
    }
}
