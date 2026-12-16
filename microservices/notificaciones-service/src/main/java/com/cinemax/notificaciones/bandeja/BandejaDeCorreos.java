package com.cinemax.notificaciones.bandeja;

import com.cinemax.common.eventos.VentaConfirmada;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class BandejaDeCorreos {

    private final CorreoDeCompraRepository correos;
    private final ObjectMapper json;
    private final Clock reloj;

    /** Guarda el correo de la compra; devuelve false si ya estaba. */
    @Transactional
    public boolean registrar(VentaConfirmada venta) {
        String carga;
        try {
            carga = json.writeValueAsString(venta);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("No se pudo guardar la compra " + venta.idCompra(), e);
        }
        return correos.registrar(venta.idCompra(), venta.idEvento(), venta.email(), carga, Instant.now(reloj)) == 1;
    }
}
