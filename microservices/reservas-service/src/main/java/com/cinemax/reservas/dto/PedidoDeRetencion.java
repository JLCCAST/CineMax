package com.cinemax.reservas.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record PedidoDeRetencion(
        @NotEmpty(message = "Elige al menos una butaca.")
        @Size(max = 10, message = "Puedes retener como máximo 10 butacas.")
        List<@NotNull Integer> idSeats) {
}
