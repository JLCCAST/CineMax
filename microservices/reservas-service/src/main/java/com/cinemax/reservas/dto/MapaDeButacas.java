package com.cinemax.reservas.dto;

import java.time.Instant;
import java.util.List;

/**
 * Estado de cada butaca de una función. {@code mia} solo es verdadero para quien
 * la retuvo; {@code misRetencionesVencen} es cuándo vence la primera de sus
 * retenciones (nulo si no tiene ninguna).
 */
public record MapaDeButacas(String idShowtime, List<Butaca> butacas, Instant misRetencionesVencen) {

    public enum Estado { LIBRE, RETENIDA, VENDIDA }

    public record Butaca(Integer idSeat, String rowLetter, Integer columnNumber, String status, String nameSeatType,
                         Estado estado, boolean mia) {
    }
}
