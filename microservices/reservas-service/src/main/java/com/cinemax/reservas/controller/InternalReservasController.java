package com.cinemax.reservas.controller;

import com.cinemax.reservas.dto.VerificacionDePago;
import com.cinemax.reservas.service.Retenciones;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Operaciones que solo usan otros servicios. El gateway no enruta /internal/**
 * y ServiceAccessFilter exige el token de servicio.
 */
@RestController
@RequestMapping("/internal/retenciones")
@RequiredArgsConstructor
public class InternalReservasController {

    private final Retenciones retenciones;

    // Llamado por facturación antes de guardar una venta: 204 si todas las
    // butacas están retenidas por ese usuario (y las aparta para el pago), 409 si no.
    @PostMapping("/verificar")
    public ResponseEntity<Void> verificar(@Valid @RequestBody VerificacionDePago pedido) {
        retenciones.verificarParaPago(pedido);
        return ResponseEntity.noContent().build();
    }
}
