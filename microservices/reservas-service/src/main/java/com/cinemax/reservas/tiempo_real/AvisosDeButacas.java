package com.cinemax.reservas.tiempo_real;

import com.cinemax.reservas.dto.MapaDeButacas.Estado;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Publica cada cambio de butacas en el canal {@link #CANAL} de Redis. Cada
 * réplica de reservas está suscrita y se lo manda a los navegadores que tiene
 * conectados (ver SuscriptorDeAvisos), así que el aviso llega aunque el que
 * mira la sala esté conectado a otra réplica.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AvisosDeButacas {

    public static final String CANAL = "reservas:butacas";

    /** Mensaje que reciben los navegadores. */
    public record Aviso(String tipo, String idShowtime, List<Integer> idSeats, Estado estado) {
        public static Aviso de(String idShowtime, List<Integer> idSeats, Estado estado) {
            return new Aviso("butacas", idShowtime, idSeats, estado);
        }
    }

    private final StringRedisTemplate redis;
    private final ObjectMapper json;

    public void publicar(String idShowtime, List<Integer> idSeats, Estado estado) {
        if (idSeats.isEmpty()) {
            return;
        }
        try {
            redis.convertAndSend(CANAL, json.writeValueAsString(Aviso.de(idShowtime, idSeats, estado)));
        } catch (JsonProcessingException | RuntimeException e) {
            // El cambio ya está en Redis: quien recargue el mapa lo verá igual.
            log.warn("No se pudo avisar el cambio de butacas de la función {}: {}", idShowtime, e.getMessage());
        }
    }
}
