package com.cinemax.reservas.service;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Nombres de las claves de Redis. */
public final class Claves {

    private static final Pattern RETENCION = Pattern.compile("^retencion:([^:]+):(\\d+)$");

    private Claves() {
    }

    /** Una butaca retenida. Valor: email, o "email|idCompra" cuando ya empezó el pago. TTL de 5 minutos. */
    public static String retencion(String idShowtime, Integer idSeat) {
        return "retencion:" + idShowtime + ":" + idSeat;
    }

    public static List<String> retenciones(String idShowtime, List<Integer> idSeats) {
        return idSeats.stream().map(id -> retencion(idShowtime, id)).toList();
    }

    /** ZSET con las butacas que retiene un usuario en una función; el puntaje es su vencimiento en ms. */
    public static String retenidasPor(String idShowtime, String email) {
        return "retenidas:" + idShowtime + ":" + email;
    }

    /** SET de las butacas vendidas de una función. */
    public static String vendidas(String idShowtime) {
        return "vendidas:" + idShowtime;
    }

    /** Marca de que las vendidas de la función ya se cargaron desde facturación. */
    public static String vendidasCargadas(String idShowtime) {
        return "vendidas:" + idShowtime + ":cargadas";
    }

    public record ButacaDeFuncion(String idShowtime, Integer idSeat) {
    }

    /** Lee una clave de retención (por ejemplo, la que avisa Redis al vencer). */
    public static Optional<ButacaDeFuncion> leerRetencion(String clave) {
        Matcher m = RETENCION.matcher(clave);
        return m.matches() ? Optional.of(new ButacaDeFuncion(m.group(1), Integer.valueOf(m.group(2))))
                : Optional.empty();
    }

    /** Dueño de una retención: lo que va antes de "|". */
    public static String duenio(String valor) {
        int i = valor.indexOf('|');
        return i < 0 ? valor : valor.substring(0, i);
    }
}
