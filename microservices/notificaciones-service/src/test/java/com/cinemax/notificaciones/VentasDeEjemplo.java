package com.cinemax.notificaciones;

import com.cinemax.common.eventos.VentaConfirmada;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/** Ventas de ejemplo para las pruebas. */
public final class VentasDeEjemplo {

    public static final String CLIENTE = "ana@cinemax.test";

    private VentasDeEjemplo() {
    }

    public static VentaConfirmada conFuncion() {
        return new VentaConfirmada(1, UUID.randomUUID(), Instant.now(), UUID.randomUUID(), 81, 7, CLIENTE, "Ana",
                "TXN-1A2B3C4D5E6F",
                new VentaConfirmada.Funcion("6b1898aeb8a61cdeb6d352e8", "La gran función", LocalDate.of(2026, 12, 19),
                        LocalTime.of(19, 30), "Sala 3"),
                1, "CineMax Lima Centro",
                List.of(new VentaConfirmada.Butaca(41, "F7", "ADULTO"), new VentaConfirmada.Butaca(42, "F8", "NINO")),
                List.of(new VentaConfirmada.Snack(1, "Gaseosa Grande", 2)),
                new BigDecimal("50.00"), new BigDecimal("10"), new BigDecimal("40.00"), "Miércoles de cine", "TARJETA");
    }

    public static VentaConfirmada soloConfiteria() {
        return new VentaConfirmada(1, UUID.randomUUID(), Instant.now(), UUID.randomUUID(), 82, 7, CLIENTE, "Ana",
                "TXN-FFEEDDCCBBAA", null, 1, "CineMax Lima Centro", List.of(),
                List.of(new VentaConfirmada.Snack(1, "Gaseosa Grande", 1)),
                new BigDecimal("12.50"), BigDecimal.ZERO, new BigDecimal("12.50"), null, "YAPE");
    }
}
