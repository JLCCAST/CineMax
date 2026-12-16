package com.cinemax.notificaciones.bandeja;

import com.cinemax.common.eventos.VentaConfirmada;
import com.cinemax.notificaciones.VentasDeEjemplo;
import com.cinemax.notificaciones.correo.Cartero;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class EnviadorDeCorreosTest {

    private static final Instant AHORA = Instant.parse("2026-12-16T15:00:00Z");

    private final Cartero cartero = mock(Cartero.class);
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
    private final EnviadorDeCorreos enviador = new EnviadorDeCorreos(mock(CorreoDeCompraRepository.class), cartero,
            json, mock(TransactionTemplate.class), Clock.fixed(AHORA, ZoneOffset.UTC), 10, 3,
            Duration.ofSeconds(5), Duration.ofMinutes(10));

    @Test
    void un_correo_enviado_queda_como_enviado() throws Exception {
        CorreoDeCompra correo = pendiente(VentasDeEjemplo.conFuncion());

        enviador.enviar(correo);

        verify(cartero).enviar(any(VentaConfirmada.class));
        assertThat(correo.getEstado()).isEqualTo(CorreoDeCompra.Estado.ENVIADO);
        assertThat(correo.getEnviadoEn()).isEqualTo(AHORA);
        assertThat(correo.getIntentos()).isEqualTo(1);
    }

    @Test
    void si_el_servidor_de_correo_no_responde_se_reintenta_despues() throws Exception {
        doThrow(new MailSendException("Mail server connection failed")).when(cartero).enviar(any());
        CorreoDeCompra correo = pendiente(VentasDeEjemplo.conFuncion());

        enviador.enviar(correo);
        assertThat(correo.getEstado()).isEqualTo(CorreoDeCompra.Estado.PENDIENTE);
        assertThat(correo.getProximoIntento()).isEqualTo(AHORA.plusSeconds(5));

        enviador.enviar(correo);
        assertThat(correo.getProximoIntento()).isEqualTo(AHORA.plusSeconds(10));
        assertThat(correo.getUltimoError()).contains("Mail server connection failed");

        enviador.enviar(correo);
        assertThat(correo.getEstado()).isEqualTo(CorreoDeCompra.Estado.FALLIDO);
        assertThat(correo.getIntentos()).isEqualTo(3);
    }

    @Test
    void un_correo_que_no_se_puede_armar_falla_sin_reintentos() throws Exception {
        CorreoDeCompra correo = pendiente(VentasDeEjemplo.conFuncion());
        correo.setCarga("esto no es JSON");

        enviador.enviar(correo);

        assertThat(correo.getEstado()).isEqualTo(CorreoDeCompra.Estado.FALLIDO);
        assertThat(correo.getIntentos()).isEqualTo(1);
    }

    @Test
    void la_espera_se_duplica_sin_pasar_de_la_maxima() {
        Duration inicial = Duration.ofSeconds(5);
        Duration maxima = Duration.ofMinutes(10);
        assertThat(EnviadorDeCorreos.espera(1, inicial, maxima)).isEqualTo(Duration.ofSeconds(5));
        assertThat(EnviadorDeCorreos.espera(2, inicial, maxima)).isEqualTo(Duration.ofSeconds(10));
        assertThat(EnviadorDeCorreos.espera(4, inicial, maxima)).isEqualTo(Duration.ofSeconds(40));
        assertThat(EnviadorDeCorreos.espera(9, inicial, maxima)).isEqualTo(maxima);
        assertThat(EnviadorDeCorreos.espera(60, inicial, maxima)).isEqualTo(maxima);
    }

    private CorreoDeCompra pendiente(VentaConfirmada venta) throws Exception {
        return CorreoDeCompra.builder()
                .idCompra(venta.idCompra())
                .idEvento(venta.idEvento())
                .email(venta.email())
                .carga(json.writeValueAsString(venta))
                .estado(CorreoDeCompra.Estado.PENDIENTE)
                .recibidoEn(AHORA)
                .proximoIntento(AHORA)
                .build();
    }
}
