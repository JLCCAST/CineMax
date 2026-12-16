package com.cinemax.analitica.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Fechas con ventas en el warehouse, sus sedes y la última carga (fechas nulas si está vacío). */
public record Filtros(LocalDate desde, LocalDate hasta, List<String> sedes, Instant ultimaCarga) {
}
