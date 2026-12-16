package com.cinemax.analitica.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.util.function.Supplier;

/**
 * El warehouse vive en otro proyecto (cinemax-analytics) y puede estar apagado o
 * vacío: en ese caso los reportes responden 503 y el resto de CineMax sigue igual.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Reportes {

    private final Warehouse warehouse;
    private final Clock reloj;

    public Filtros filtros() {
        return consultar(warehouse::filtros);
    }

    /** Sin fechas, toma todo lo que hay en el warehouse. */
    public Tablero tablero(LocalDate desde, LocalDate hasta, String sede) {
        if (desde != null && hasta != null && desde.isAfter(hasta)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "La fecha inicial es posterior a la final.");
        }
        String soloSede = sede == null || sede.isBlank() ? null : sede.trim();
        return consultar(() -> {
            LocalDate inicio = desde;
            LocalDate fin = hasta;
            if (inicio == null || fin == null) {
                Filtros disponibles = warehouse.filtros();
                LocalDate hoy = LocalDate.now(reloj);
                inicio = inicio != null ? inicio : disponibles.desde() != null ? disponibles.desde() : hoy;
                fin = fin != null ? fin : disponibles.hasta() != null ? disponibles.hasta() : hoy;
            }
            return warehouse.tablero(inicio, fin, soloSede);
        });
    }

    private <T> T consultar(Supplier<T> consulta) {
        try {
            return consulta.get();
        } catch (BadSqlGrammarException e) {
            // Las vistas no existen: el warehouse está, pero todavía no se cargó.
            log.warn("El warehouse no tiene las vistas semantic: {}", e.getMostSpecificCause().getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "El warehouse todavía no tiene los datos de CineMax.");
        } catch (DataAccessException e) {
            log.warn("No se pudo consultar el warehouse: {}", e.getMostSpecificCause().getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "El warehouse no está disponible.");
        }
    }
}
