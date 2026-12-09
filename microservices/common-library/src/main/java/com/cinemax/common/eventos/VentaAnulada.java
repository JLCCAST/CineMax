package com.cinemax.common.eventos;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Una compra que ya había pasado las validaciones no se pudo completar: la
 * venta se deshizo y lo que se había descontado se devolvió. Quien tenga algo
 * apartado para esa compra (por ejemplo, butacas retenidas) lo libera.
 *
 * <p>{@code codigo} y {@code motivo} son el estado HTTP y el mensaje que recibió
 * el cliente. {@code email} identifica al usuario en reservas (es el sujeto del JWT).
 */
public record VentaAnulada(
        int version,
        UUID idEvento,
        Instant ocurridoEn,
        UUID idCompra,
        Integer idUser,
        String email,
        String idShowtime,
        List<Integer> idSeats,
        int codigo,
        String motivo) {
}
