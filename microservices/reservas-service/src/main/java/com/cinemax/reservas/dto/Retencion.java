package com.cinemax.reservas.dto;

import java.time.Instant;
import java.util.List;

/** Butacas retenidas para quien las pidió y cuándo vencen. */
public record Retencion(String idShowtime, List<Integer> idSeats, Instant vence) {
}
