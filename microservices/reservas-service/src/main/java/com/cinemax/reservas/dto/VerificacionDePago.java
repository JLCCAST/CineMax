package com.cinemax.reservas.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

/** Lo que manda facturación antes de guardar una venta (ver Retenciones.verificarParaPago). */
public record VerificacionDePago(
        @NotBlank String idShowtime,
        @NotEmpty List<@NotNull Integer> idSeats,
        @NotBlank String email,
        @NotNull UUID idCompra) {
}
