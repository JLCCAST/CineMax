package com.cinemax.reservas.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;

@FeignClient(name = "sucursales-service")
public interface SucursalesClient {

    record Butaca(Integer idSeat, String rowName, Integer columnNumber, String status, String nameSeatType,
                  Integer idRoom) {
    }

    @GetMapping("/internal/rooms/{idRoom}/seats")
    List<Butaca> butacasDeLaSala(@PathVariable("idRoom") Integer idRoom);
}
