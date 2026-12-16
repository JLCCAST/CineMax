package com.cinemax.notificaciones.correo;

import com.cinemax.common.eventos.VentaConfirmada;
import lombok.Builder;
import lombok.Value;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Los datos de la compra listos para el correo: fechas en español y montos en soles. */
@Value
@Builder
public class ResumenDeCompra {

    static final Locale ES = Locale.forLanguageTag("es-PE");
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", ES);
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");

    String asunto;
    String saludo;
    String mensaje;
    boolean conFuncion;
    String titulo;
    String cuando;
    String donde;
    List<Linea> lineas;
    String subtotal;
    String etiquetaDescuento;
    String descuento;
    String total;
    String metodoPago;
    String codigo;

    @Value
    public static class Linea {
        String descripcion;
        String detalle;
    }

    public static ResumenDeCompra de(VentaConfirmada venta) {
        VentaConfirmada.Funcion funcion = venta.funcion();
        boolean conFuncion = funcion != null;
        List<Linea> lineas = new ArrayList<>();
        if (venta.butacas() != null) {
            venta.butacas().forEach(b -> lineas.add(new Linea(
                    b.codigo() != null ? "Butaca " + b.codigo() : "Butaca", tarifa(b.tarifa()))));
        }
        if (venta.snacks() != null) {
            venta.snacks().forEach(s -> lineas.add(new Linea(s.nombre(), "× " + s.cantidad())));
        }
        boolean conDescuento = venta.descuento() != null && venta.descuento().signum() > 0;
        String nombre = venta.nombre() == null ? "" : venta.nombre().trim();

        return ResumenDeCompra.builder()
                .asunto(conFuncion ? "Tus entradas para " + funcion.pelicula() : "Tu pedido de confitería en CineMax")
                .saludo(nombre.isEmpty() ? "Hola:" : "Hola, " + nombre + ":")
                .mensaje(conFuncion
                        ? "Tu compra está confirmada. Muestra este código QR en la entrada de la sala."
                        : "Tu pedido está confirmado. Muestra este código QR en la confitería para recogerlo.")
                .conFuncion(conFuncion)
                .titulo(conFuncion ? funcion.pelicula() : "Pedido de confitería")
                .cuando(conFuncion ? cuando(funcion) : null)
                .donde(unir(venta.venueName(), conFuncion ? funcion.sala() : null))
                .lineas(List.copyOf(lineas))
                .subtotal(soles(venta.subtotal()))
                .etiquetaDescuento(conDescuento
                        ? (venta.promocion() != null ? "Descuento (" + venta.promocion() + ")" : "Descuento")
                        : null)
                .descuento(conDescuento ? "- " + soles(venta.descuento()) : null)
                .total(soles(venta.total()))
                .metodoPago(metodoPago(venta.metodoPago()))
                .codigo(venta.qrCodeData())
                .build();
    }

    /** La versión de texto plano, para los lectores de correo que no muestran HTML. */
    public String texto(String enlaceCompras) {
        StringBuilder texto = new StringBuilder();
        texto.append(saludo).append("\n\n").append(mensaje).append("\n\n").append(titulo).append('\n');
        if (cuando != null) {
            texto.append(cuando).append('\n');
        }
        if (donde != null) {
            texto.append(donde).append('\n');
        }
        texto.append('\n');
        lineas.forEach(l -> texto.append(l.getDescripcion()).append(" - ").append(l.getDetalle()).append('\n'));
        texto.append("Subtotal: ").append(subtotal).append('\n');
        if (descuento != null) {
            texto.append(etiquetaDescuento).append(": ").append(descuento).append('\n');
        }
        texto.append("Total: ").append(total).append('\n');
        if (metodoPago != null) {
            texto.append("Pagado con: ").append(metodoPago).append('\n');
        }
        if (codigo != null) {
            texto.append("\nCódigo de la compra: ").append(codigo).append('\n');
        }
        texto.append("Mis compras: ").append(enlaceCompras).append('\n');
        return texto.toString();
    }

    private static String cuando(VentaConfirmada.Funcion funcion) {
        String fecha = funcion.fecha() == null ? null : mayuscula(funcion.fecha().format(FECHA));
        String hora = funcion.hora() == null ? null : funcion.hora().format(HORA);
        return unir(fecha, hora);
    }

    private static String unir(String... partes) {
        String unido = Stream.of(partes).filter(Objects::nonNull).filter(p -> !p.isBlank())
                .collect(Collectors.joining(" · "));
        return unido.isEmpty() ? null : unido;
    }

    static String soles(BigDecimal monto) {
        return "S/ " + (monto == null ? BigDecimal.ZERO : monto).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String tarifa(String codigo) {
        if (codigo == null) {
            return "Entrada";
        }
        return switch (codigo) {
            case "ADULTO" -> "Adulto";
            case "NINO" -> "Niño";
            case "ADULTO_MAYOR" -> "Adulto mayor";
            case "DISCAPACITADO" -> "Persona con discapacidad";
            default -> mayuscula(codigo.replace('_', ' ').toLowerCase(ES));
        };
    }

    private static String metodoPago(String metodo) {
        return metodo == null ? null : mayuscula(metodo.toLowerCase(ES));
    }

    private static String mayuscula(String texto) {
        return texto.isEmpty() ? texto : texto.substring(0, 1).toUpperCase(ES) + texto.substring(1);
    }
}
