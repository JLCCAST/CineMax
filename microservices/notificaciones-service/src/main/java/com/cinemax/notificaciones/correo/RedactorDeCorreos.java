package com.cinemax.notificaciones.correo;

import com.cinemax.common.eventos.VentaConfirmada;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

/** Arma el correo de una compra: asunto, HTML (templates/correo/compra.html), texto plano y QR. */
@Component
public class RedactorDeCorreos {

    public record Correo(String destinatario, String asunto, String texto, String html, byte[] qr) {
    }

    // El QR se dibuja a 300 px y el correo lo muestra a 200 px, para que se vea nítido.
    private static final int LADO_QR = 300;

    private final ITemplateEngine plantillas;
    private final String enlaceCompras;

    public RedactorDeCorreos(ITemplateEngine plantillas,
                             @Value("${app.frontend-url:http://localhost:4200}") String frontendUrl) {
        this.plantillas = plantillas;
        this.enlaceCompras = frontendUrl.replaceAll("/+$", "") + "/profile?tab=compras";
    }

    public Correo redactar(VentaConfirmada venta) {
        ResumenDeCompra resumen = ResumenDeCompra.de(venta);
        Context contexto = new Context(ResumenDeCompra.ES);
        contexto.setVariable("r", resumen);
        contexto.setVariable("enlaceCompras", enlaceCompras);
        String html = plantillas.process("correo/compra", contexto);
        byte[] qr = resumen.getCodigo() == null ? null : CodigoQr.png(resumen.getCodigo(), LADO_QR);
        return new Correo(venta.email(), resumen.getAsunto(), resumen.texto(enlaceCompras), html, qr);
    }
}
