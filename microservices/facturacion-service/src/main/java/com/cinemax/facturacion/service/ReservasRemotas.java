package com.cinemax.facturacion.service;

import com.cinemax.facturacion.client.Circuitos;
import com.cinemax.facturacion.client.ConfiteriaClient;
import com.cinemax.facturacion.client.ReservasClient;
import com.cinemax.facturacion.dto.external.MovimientoStockDTO;
import com.cinemax.facturacion.promociones.CotizacionService.LineaSnack;
import com.cinemax.common.error.FeignExceptionHandler;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;


// Lo que la compra hace en otros servicios de forma síncrona: comprobar en
// reservas que las butacas están retenidas por el usuario y descontar el stock
// de confitería, todo o nada. Las butacas vendidas las marcan reservas y
// cartelera al recibir VentaConfirmada (ver eventos/RegistroDeEventos).
@Slf4j
@Component
@RequiredArgsConstructor
public class ReservasRemotas {

    private final ConfiteriaClient confiteriaClient;
    private final ReservasClient reservasClient;
    private final Circuitos circuitos;

    // Si las butacas no están retenidas por este usuario, reservas responde 409 y
    // la compra no sigue. Si lo están, quedan marcadas con idCompra: si la venta
    // se deshace, VentaAnulada libera justo esas.
    public void verificarRetencion(String idShowtime, List<Integer> idSeats, String email, UUID idCompra) {
        ejecutar("reservas", () -> reservasClient.verificar(
                new ReservasClient.VerificacionDePago(idShowtime, idSeats, email, idCompra)));
    }

    public void descontarStock(Integer idVenue, List<LineaSnack> snacks) {
        if (snacks.isEmpty()) {
            return;
        }
        MovimientoStockDTO movimiento = new MovimientoStockDTO(idVenue, snacks.stream()
                .map(s -> new MovimientoStockDTO.Item(s.idSnack(), s.quantity()))
                .toList());
        ejecutar("confiteria", () -> confiteriaClient.descontarStock(movimiento));
        alDeshacer("los snacks de la sede " + idVenue, () -> confiteriaClient.reponerStock(movimiento));
    }

    // Un rechazo del otro servicio (409 o 404) le llega al cliente con el mismo código y mensaje.
    // Los descuentos pasan por el circuit breaker; las devoluciones (alDeshacer) no:
    // si el servicio volvió, hay que intentar devolver aunque el circuito siga abierto.
    private void ejecutar(String servicio, Runnable llamada) {
        try {
            circuitos.ejecutar(servicio, llamada);
        } catch (FeignException e) {
            if (e.status() == 409 || e.status() == 404) {
                throw new ResponseStatusException(HttpStatus.valueOf(e.status()), FeignExceptionHandler.mensajeRemoto(e));
            }
            throw e;
        }
    }

    private static void alDeshacer(String que, Runnable compensacion) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                try {
                    compensacion.run();
                    log.info("Venta deshecha: se devolvieron {}.", que);
                } catch (RuntimeException e) {
                    // No hay a quién más avisar: queda en el log para corregirlo a mano.
                    log.error("Venta deshecha, pero no se pudieron devolver {}: {}", que, e.getMessage());
                }
            }
        });
    }
}
