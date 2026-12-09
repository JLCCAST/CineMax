package com.cinemax.reservas.tiempo_real;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.regex.Pattern;

/**
 * /api/reservas/ws?funcion={idShowtime}: quien mira el mapa de una función
 * recibe un aviso cada vez que una de sus butacas cambia de estado. Es solo de
 * lectura; los cambios se piden por la API REST.
 */
@Component
@RequiredArgsConstructor
public class ButacasWebSocket extends TextWebSocketHandler {

    private static final String FUNCION = "funcion";
    private static final Pattern ID_VALIDO = Pattern.compile("^[A-Za-z0-9]{1,64}$");

    private final SesionesEnVivo sesiones;

    @Override
    public void afterConnectionEstablished(WebSocketSession sesion) throws Exception {
        String idShowtime = idShowtime(sesion);
        if (idShowtime == null) {
            sesion.close(CloseStatus.POLICY_VIOLATION.withReason("Falta la función."));
            return;
        }
        sesion.getAttributes().put(FUNCION, idShowtime);
        sesiones.agregar(idShowtime, sesion)
                .sendMessage(new TextMessage("{\"tipo\":\"conectado\",\"idShowtime\":\"" + idShowtime + "\"}"));
    }

    @Override
    public void afterConnectionClosed(WebSocketSession sesion, CloseStatus estado) {
        Object idShowtime = sesion.getAttributes().get(FUNCION);
        if (idShowtime != null) {
            sesiones.quitar(idShowtime.toString(), sesion);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession sesion, TextMessage mensaje) {
        // Solo lectura: lo que mande el navegador se ignora.
    }

    private static String idShowtime(WebSocketSession sesion) {
        if (sesion.getUri() == null) {
            return null;
        }
        String id = UriComponentsBuilder.fromUri(sesion.getUri()).build().getQueryParams().getFirst(FUNCION);
        return id != null && ID_VALIDO.matcher(id).matches() ? id : null;
    }
}
