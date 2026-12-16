package com.cinemax.notificaciones.correo;

import com.cinemax.common.eventos.VentaConfirmada;
import com.cinemax.notificaciones.VentasDeEjemplo;
import org.junit.jupiter.api.Test;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RedactorDeCorreosTest {

    private final RedactorDeCorreos redactor = new RedactorDeCorreos(motor(), "http://localhost:4200/");

    @Test
    void el_correo_de_una_compra_lleva_la_funcion_las_butacas_y_el_total() {
        RedactorDeCorreos.Correo correo = redactor.redactar(VentasDeEjemplo.conFuncion());

        assertThat(correo.destinatario()).isEqualTo(VentasDeEjemplo.CLIENTE);
        assertThat(correo.asunto()).isEqualTo("Tus entradas para La gran función");
        assertThat(correo.html())
                .contains("Hola, Ana:", "La gran función", "Sábado 19 de diciembre · 19:30",
                        "CineMax Lima Centro · Sala 3", "Butaca F7", "Adulto", "Butaca F8", "Niño",
                        "Gaseosa Grande", "× 2", "S/ 50.00", "Descuento (Miércoles de cine)", "- S/ 10.00",
                        "S/ 40.00", "Tarjeta", "cid:qr", "TXN-1A2B3C4D5E6F",
                        "http://localhost:4200/profile?tab=compras");
        assertThat(correo.texto())
                .contains("La gran función", "Butaca F7 - Adulto", "Total: S/ 40.00",
                        "Código de la compra: TXN-1A2B3C4D5E6F")
                .doesNotContain("<");
        assertThat(correo.qr()).isNotEmpty();
    }

    @Test
    void un_pedido_solo_de_confiteria_tiene_su_propio_asunto_y_no_muestra_funcion() {
        RedactorDeCorreos.Correo correo = redactor.redactar(VentasDeEjemplo.soloConfiteria());

        assertThat(correo.asunto()).isEqualTo("Tu pedido de confitería en CineMax");
        assertThat(correo.html())
                .contains("Pedido de confitería", "CineMax Lima Centro", "Gaseosa Grande", "S/ 12.50", "Yape",
                        "recogerlo")
                .doesNotContain("Butaca", "Descuento", "Sala");
        assertThat(correo.qr()).isNotEmpty();
    }

    @Test
    void los_datos_del_cliente_se_escapan_en_el_html() {
        VentaConfirmada base = VentasDeEjemplo.soloConfiteria();
        VentaConfirmada venta = new VentaConfirmada(1, base.idEvento(), base.ocurridoEn(), base.idCompra(),
                base.idTransaction(), base.idUser(), base.email(), "<b>Ana</b>", base.qrCodeData(), null,
                base.idVenue(), base.venueName(), List.of(), base.snacks(), base.subtotal(), base.descuento(),
                base.total(), null, base.metodoPago());

        assertThat(redactor.redactar(venta).html()).contains("&lt;b&gt;Ana&lt;/b&gt;").doesNotContain("<b>Ana");
    }

    private static SpringTemplateEngine motor() {
        ClassLoaderTemplateResolver plantillas = new ClassLoaderTemplateResolver();
        plantillas.setPrefix("templates/");
        plantillas.setSuffix(".html");
        plantillas.setTemplateMode(TemplateMode.HTML);
        plantillas.setCharacterEncoding("UTF-8");
        SpringTemplateEngine motor = new SpringTemplateEngine();
        motor.setTemplateResolver(plantillas);
        return motor;
    }
}
