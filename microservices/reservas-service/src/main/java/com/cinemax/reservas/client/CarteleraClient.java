package com.cinemax.reservas.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.time.LocalDate;
import java.time.LocalTime;

@FeignClient(name = "cartelera-service")
public interface CarteleraClient {

    // Lo que reservas necesita de una función: su sala y si todavía se vende.
    record Funcion(String idShowtime, String status, LocalDate showDate, LocalTime startTime, Integer idRoom) {
    }

    @GetMapping("/internal/showtimes/{id}/contexto-venta")
    Funcion funcion(@PathVariable("id") String idShowtime);
}
