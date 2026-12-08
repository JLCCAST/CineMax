package com.cinemax.cartelera.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@FeignClient(name = "facturacion-service")
public interface FacturacionClient {

    record VentasDeFuncion(long entradasVendidas) {
    }

    // Entradas vendidas de una función, contadas en las ventas de facturación.
    @GetMapping("/internal/showtimes/{idShowtime}/ventas")
    VentasDeFuncion ventas(@PathVariable("idShowtime") String idShowtime);
}
