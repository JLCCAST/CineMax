package com.cinemax.notificaciones.bandeja;

import com.cinemax.common.eventos.VentaConfirmada;
import com.cinemax.notificaciones.correo.Cartero;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Envía los correos pendientes de la bandeja.
 *
 * <p>Si el servidor de correo no responde, reintenta con una espera que se
 * duplica (5 s, 10 s, 20 s..., hasta {@code espera-maxima}) y, al llegar a
 * {@code max-intentos}, el correo pasa a FALLIDO. Si el correo no se puede armar
 * con los datos de la compra, pasa a FALLIDO de inmediato.
 *
 * <p>La entrega es "al menos una vez": si el servicio se cae después de que el
 * servidor SMTP aceptó el correo y antes del UPDATE, el correo sale de nuevo.
 */
@Slf4j
@Component
public class EnviadorDeCorreos {

    private final CorreoDeCompraRepository correos;
    private final Cartero cartero;
    private final ObjectMapper json;
    private final TransactionTemplate transaccion;
    private final Clock reloj;
    private final int lote;
    private final int maxIntentos;
    private final Duration esperaInicial;
    private final Duration esperaMaxima;

    public EnviadorDeCorreos(CorreoDeCompraRepository correos, Cartero cartero, ObjectMapper json,
                             TransactionTemplate transaccion, Clock reloj,
                             @Value("${cinemax.correos.lote:10}") int lote,
                             @Value("${cinemax.correos.max-intentos:8}") int maxIntentos,
                             @Value("${cinemax.correos.espera-inicial:PT5S}") Duration esperaInicial,
                             @Value("${cinemax.correos.espera-maxima:PT10M}") Duration esperaMaxima) {
        this.correos = correos;
        this.cartero = cartero;
        this.json = json;
        this.transaccion = transaccion;
        this.reloj = reloj;
        this.lote = lote;
        this.maxIntentos = maxIntentos;
        this.esperaInicial = esperaInicial;
        this.esperaMaxima = esperaMaxima;
    }

    @Scheduled(fixedDelayString = "${cinemax.correos.intervalo:PT1S}")
    public void enviarPendientes() {
        transaccion.executeWithoutResult(estado ->
                correos.tomarPendientes(Instant.now(reloj), lote).forEach(this::enviar));
    }

    void enviar(CorreoDeCompra correo) {
        correo.setIntentos(correo.getIntentos() + 1);
        try {
            cartero.enviar(json.readValue(correo.getCarga(), VentaConfirmada.class));
            correo.setEstado(CorreoDeCompra.Estado.ENVIADO);
            correo.setEnviadoEn(Instant.now(reloj));
            correo.setUltimoError(null);
            log.info("Compra {}: correo enviado (intento {}).", correo.getIdCompra(), correo.getIntentos());
        } catch (MailSendException | MailAuthenticationException e) {
            reintentarDespues(correo, e);
        } catch (Exception e) {
            correo.setUltimoError(resumir(e));
            correo.setEstado(CorreoDeCompra.Estado.FALLIDO);
            log.error("Compra {}: el correo no se pudo armar y queda FALLIDO. {}", correo.getIdCompra(),
                    correo.getUltimoError());
        }
    }

    private void reintentarDespues(CorreoDeCompra correo, Exception e) {
        correo.setUltimoError(resumir(e));
        if (correo.getIntentos() >= maxIntentos) {
            correo.setEstado(CorreoDeCompra.Estado.FALLIDO);
            log.error("Compra {}: correo marcado como FALLIDO tras {} intentos. Último error: {}",
                    correo.getIdCompra(), correo.getIntentos(), correo.getUltimoError());
            return;
        }
        Duration espera = espera(correo.getIntentos(), esperaInicial, esperaMaxima);
        correo.setProximoIntento(Instant.now(reloj).plus(espera));
        log.warn("Compra {}: no se pudo enviar el correo (intento {} de {}); se reintenta en {} s. {}",
                correo.getIdCompra(), correo.getIntentos(), maxIntentos, espera.toSeconds(), correo.getUltimoError());
    }

    private static String resumir(Exception e) {
        String error = e.getClass().getSimpleName() + ": " + e.getMessage();
        return error.length() > 500 ? error.substring(0, 500) : error;
    }

    // La inicial tras el primer intento fallido, luego el doble cada vez, sin pasar de la máxima.
    static Duration espera(int intentos, Duration inicial, Duration maxima) {
        int exponente = Math.min(Math.max(intentos - 1, 0), 20);
        Duration espera = inicial.multipliedBy(1L << exponente);
        return espera.compareTo(maxima) > 0 ? maxima : espera;
    }
}
