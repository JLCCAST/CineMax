package com.cinemax.common.eventos;

/**
 * Nombres del exchange, las claves y los tipos de los eventos de venta.
 *
 * <p>Facturación publica en el exchange {@link #EXCHANGE} (tipo topic). Cada
 * consumidor declara su propia cola, la vincula con la clave que le interesa y
 * manda los mensajes que no puede procesar al exchange {@link #DLX}.
 */
public final class Ventas {

    public static final String EXCHANGE = "cinemax.ventas";
    public static final String DLX = "cinemax.ventas.dlx";

    public static final String CLAVE_CONFIRMADA = "venta.confirmada";
    public static final String CLAVE_ANULADA = "venta.anulada";

    public static final String TIPO_CONFIRMADA = "VentaConfirmada";
    public static final String TIPO_ANULADA = "VentaAnulada";

    public static final int VERSION = 1;

    private Ventas() {
    }
}
