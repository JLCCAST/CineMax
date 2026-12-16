package com.cinemax.analitica.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Todo lo que muestra la página de reportes para un rango de fechas y, si se elige, una sede. */
public record Tablero(
        LocalDate desde,
        LocalDate hasta,
        String sede,
        Instant ultimaCarga,
        Resumen resumen,
        List<PorDia> ventasPorDia,
        List<Fila> peliculas,
        List<Fila> sedes,
        List<Franja> franjas,
        List<Fila> confiteria,
        List<Fila> promociones,
        List<Fila> metodosPago) {

    /** {@code ocupacion} es vendidas / capacidad de las funciones programadas (0 a 1). */
    public record Resumen(long compras, BigDecimal ingresos, BigDecimal ticketPromedio, long entradas,
                          BigDecimal descuentos, BigDecimal ingresoConfiteria, BigDecimal ocupacion) {
    }

    public record PorDia(LocalDate fecha, long compras, BigDecimal ingresos) {
    }

    /** Una barra de un gráfico: qué es, cuántas unidades y cuánto dinero. */
    public record Fila(String nombre, long cantidad, BigDecimal importe) {
    }

    public record Franja(String franja, long funciones, long vendidas, long capacidad, BigDecimal ocupacion) {
    }
}
