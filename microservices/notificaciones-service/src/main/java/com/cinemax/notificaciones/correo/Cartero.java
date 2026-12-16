package com.cinemax.notificaciones.correo;

import com.cinemax.common.eventos.VentaConfirmada;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/** Manda por SMTP el correo de una compra, con el QR incrustado (cid:qr). */
@Component
public class Cartero {

    private final JavaMailSender servidor;
    private final RedactorDeCorreos redactor;
    private final String remitente;

    public Cartero(JavaMailSender servidor, RedactorDeCorreos redactor,
                   @Value("${cinemax.correos.remitente:CineMax <no-responder@cinemax.local>}") String remitente) {
        this.servidor = servidor;
        this.redactor = redactor;
        this.remitente = remitente;
    }

    public void enviar(VentaConfirmada venta) {
        RedactorDeCorreos.Correo correo = redactor.redactar(venta);
        servidor.send(mensaje -> {
            MimeMessageHelper partes = new MimeMessageHelper(mensaje, MimeMessageHelper.MULTIPART_MODE_MIXED_RELATED,
                    "UTF-8");
            partes.setFrom(remitente);
            partes.setTo(correo.destinatario());
            partes.setSubject(correo.asunto());
            partes.setText(correo.texto(), correo.html());
            // Después de setText: así los lectores de correo resuelven la referencia cid:qr.
            if (correo.qr() != null) {
                partes.addInline("qr", new ByteArrayResource(correo.qr()), "image/png");
            }
        });
    }
}
