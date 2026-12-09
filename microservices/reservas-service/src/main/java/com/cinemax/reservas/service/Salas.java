package com.cinemax.reservas.service;

import com.cinemax.reservas.client.CarteleraClient;
import com.cinemax.reservas.client.CarteleraClient.Funcion;
import com.cinemax.reservas.client.SucursalesClient;
import com.cinemax.reservas.client.SucursalesClient.Butaca;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * La función (de cartelera) y las butacas de su sala (de sucursales). Se
 * guardan un minuto en memoria: el mapa se pide seguido y la sala casi nunca
 * cambia.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Salas {

    private static final Duration VIGENCIA = Duration.ofMinutes(1);

    public record Sala(Funcion funcion, List<Butaca> butacas, Instant leida) {
    }

    private final CarteleraClient cartelera;
    private final SucursalesClient sucursales;
    private final Clock reloj;
    private final Map<String, Sala> leidas = new ConcurrentHashMap<>();

    public Sala de(String idShowtime) {
        Sala guardada = leidas.get(idShowtime);
        if (guardada != null && guardada.leida().plus(VIGENCIA).isAfter(reloj.instant())) {
            return guardada;
        }
        Sala sala = leer(idShowtime);
        leidas.put(idShowtime, sala);
        return sala;
    }

    private Sala leer(String idShowtime) {
        Funcion funcion;
        try {
            funcion = cartelera.funcion(idShowtime);
        } catch (FeignException.NotFound e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Función no encontrada.");
        } catch (FeignException e) {
            throw noDisponible("cartelera", e);
        }
        if (funcion.idRoom() == null) {
            throw new IllegalStateException("La función no tiene sala asignada.");
        }
        try {
            return new Sala(funcion, sucursales.butacasDeLaSala(funcion.idRoom()), reloj.instant());
        } catch (FeignException e) {
            throw noDisponible("sucursales", e);
        }
    }

    private static ResponseStatusException noDisponible(String servicio, FeignException e) {
        log.warn("No se pudo leer la sala desde {}: {}", servicio, e.getMessage());
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "No se pudo cargar la sala por ahora. Intenta de nuevo en unos segundos.");
    }
}
