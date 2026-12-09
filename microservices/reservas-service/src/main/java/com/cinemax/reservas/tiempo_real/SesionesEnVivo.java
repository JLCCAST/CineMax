package com.cinemax.reservas.tiempo_real;

import com.cinemax.reservas.tiempo_real.AvisosDeButacas.Aviso;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Navegadores conectados a esta réplica, agrupados por función. */
@Slf4j
@Component
@RequiredArgsConstructor
public class SesionesEnVivo {

    private static final int LIMITE_DE_ENVIO_MS = 5_000;
    private static final int BUFFER_BYTES = 64 * 1024;

    private final ObjectMapper json;
    private final Map<String, Set<WebSocketSession>> porFuncion = new ConcurrentHashMap<>();

    public WebSocketSession agregar(String idShowtime, WebSocketSession sesion) {
        WebSocketSession segura = new ConcurrentWebSocketSessionDecorator(sesion, LIMITE_DE_ENVIO_MS, BUFFER_BYTES);
        porFuncion.computeIfAbsent(idShowtime, k -> ConcurrentHashMap.newKeySet()).add(segura);
        return segura;
    }

    public void quitar(String idShowtime, WebSocketSession sesion) {
        Set<WebSocketSession> sesiones = porFuncion.get(idShowtime);
        if (sesiones == null) {
            return;
        }
        sesiones.removeIf(s -> s.getId().equals(sesion.getId()));
        porFuncion.computeIfPresent(idShowtime, (k, v) -> v.isEmpty() ? null : v);
    }

    public void enviar(Aviso aviso) {
        Set<WebSocketSession> sesiones = porFuncion.get(aviso.idShowtime());
        if (sesiones == null || sesiones.isEmpty()) {
            return;
        }
        TextMessage mensaje;
        try {
            mensaje = new TextMessage(json.writeValueAsString(aviso));
        } catch (JsonProcessingException e) {
            log.warn("No se pudo convertir el aviso a JSON: {}", e.getMessage());
            return;
        }
        for (WebSocketSession sesion : sesiones) {
            try {
                if (sesion.isOpen()) {
                    sesion.sendMessage(mensaje);
                }
            } catch (IOException | RuntimeException e) {
                log.debug("No se pudo avisar a la sesión {}: {}", sesion.getId(), e.getMessage());
            }
        }
    }

    // Sin tráfico, algunos proxies cortan la conexión: un ping cada 25 s la mantiene viva.
    @Scheduled(fixedRate = 25_000)
    public void mantenerVivas() {
        porFuncion.values().forEach(sesiones -> sesiones.forEach(sesion -> {
            try {
                if (sesion.isOpen()) {
                    sesion.sendMessage(new PingMessage());
                }
            } catch (IOException | RuntimeException e) {
                log.debug("Ping fallido a la sesión {}: {}", sesion.getId(), e.getMessage());
            }
        }));
    }
}
