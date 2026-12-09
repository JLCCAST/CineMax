package com.cinemax.facturacion.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;
import java.util.UUID;

@FeignClient(name = "reservas-service")
public interface ReservasClient {

    record VerificacionDePago(String idShowtime, List<Integer> idSeats, String email, UUID idCompra) {
    }

    // 204 si todas las butacas están retenidas por ese usuario; 409 si no.
    @PostMapping("/internal/retenciones/verificar")
    void verificar(@RequestBody VerificacionDePago pedido);
}
