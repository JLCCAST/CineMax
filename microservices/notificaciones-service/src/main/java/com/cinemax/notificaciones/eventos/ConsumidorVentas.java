package com.cinemax.notificaciones.eventos;

import com.cinemax.common.eventos.VentaConfirmada;
import com.cinemax.notificaciones.bandeja.BandejaDeCorreos;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * Deja cada venta confirmada en la bandeja de correos y confirma el mensaje. El
 * envío va aparte (EnviadorDeCorreos), así una caída del SMTP no frena la cola.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConsumidorVentas {

    private final BandejaDeCorreos bandeja;

    @RabbitListener(queues = EventosConfig.COLA)
    public void ventaConfirmada(VentaConfirmada venta) {
        if (venta == null || venta.idCompra() == null || venta.idEvento() == null) {
            throw new AmqpRejectAndDontRequeueException("VentaConfirmada sin idCompra o sin idEvento.");
        }
        if (venta.email() == null || venta.email().isBlank()) {
            throw new AmqpRejectAndDontRequeueException("VentaConfirmada sin email (compra " + venta.idCompra() + ").");
        }
        if (bandeja.registrar(venta)) {
            log.info("Compra {}: correo en la bandeja.", venta.idCompra());
        } else {
            log.info("Compra {} ya estaba en la bandeja: se descarta el duplicado.", venta.idCompra());
        }
    }
}
