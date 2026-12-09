package com.cinemax.reservas.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import java.util.List;

@FeignClient(name = "facturacion-service")
public interface FacturacionClient {

    // Butacas ya vendidas de una función. Reservas las carga una vez por función;
    // después las mantiene al día con VentaConfirmada.
    @GetMapping("/internal/showtimes/{id}/butacas-vendidas")
    List<Integer> butacasVendidas(@PathVariable("id") String idShowtime);
}
