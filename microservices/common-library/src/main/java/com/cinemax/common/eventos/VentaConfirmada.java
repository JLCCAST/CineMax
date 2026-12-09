package com.cinemax.common.eventos;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

/**
 * Una venta quedó guardada en facturación. Lleva todo lo que necesitan los
 * consumidores (butacas vendidas, correo con el QR) para no tener que volver a
 * preguntarle a facturación.
 *
 * <p>{@code funcion} es nulo en un pedido solo de confitería. {@code idCompra}
 * identifica la compra en todos los eventos y sirve para descartar duplicados.
 */
public record VentaConfirmada(
        int version,
        UUID idEvento,
        Instant ocurridoEn,
        UUID idCompra,
        Integer idTransaction,
        Integer idUser,
        String email,
        String nombre,
        String qrCodeData,
        Funcion funcion,
        Integer idVenue,
        String venueName,
        List<Butaca> butacas,
        List<Snack> snacks,
        BigDecimal subtotal,
        BigDecimal descuento,
        BigDecimal total,
        String promocion,
        String metodoPago) {

    public record Funcion(String idShowtime, String pelicula, LocalDate fecha, LocalTime hora, String sala) {
    }

    public record Butaca(Integer idSeat, String codigo, String tarifa) {
    }

    public record Snack(Integer idSnack, String nombre, int cantidad) {
    }
}
