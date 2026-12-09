package com.cinemax.reservas.controller;

import com.cinemax.common.security.AuthenticatedUser;
import com.cinemax.reservas.dto.MapaDeButacas;
import com.cinemax.reservas.dto.PedidoDeRetencion;
import com.cinemax.reservas.dto.Retencion;
import com.cinemax.reservas.service.Retenciones;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * Mapa de butacas y retenciones. Retener o liberar lo hace el propio cliente,
 * así que basta con tener sesión; cada uno solo libera lo suyo.
 */
@RestController
@RequestMapping("/api/reservas/funciones/{idShowtime}")
@RequiredArgsConstructor
public class ReservasController {

    private final Retenciones retenciones;

    // Público. Con sesión, además marca las butacas propias y cuándo vencen.
    @GetMapping("/butacas")
    public MapaDeButacas mapa(@PathVariable String idShowtime, @AuthenticationPrincipal AuthenticatedUser usuario) {
        return retenciones.mapa(idShowtime, usuario == null ? null : usuario.getEmail());
    }

    @PostMapping("/retenciones")
    @PreAuthorize("isAuthenticated()")
    public Retencion retener(@PathVariable String idShowtime, @Valid @RequestBody PedidoDeRetencion pedido,
                             @AuthenticationPrincipal AuthenticatedUser usuario) {
        return retenciones.retener(idShowtime, pedido.idSeats(), usuario.getEmail());
    }

    @DeleteMapping("/retenciones/{idSeat}")
    @PreAuthorize("isAuthenticated()")
    public Map<String, List<Integer>> liberar(@PathVariable String idShowtime, @PathVariable Integer idSeat,
                                              @AuthenticationPrincipal AuthenticatedUser usuario) {
        return Map.of("liberadas", retenciones.liberar(idShowtime, List.of(idSeat), usuario.getEmail()));
    }

    @DeleteMapping("/retenciones")
    @PreAuthorize("isAuthenticated()")
    public Map<String, List<Integer>> liberarTodas(@PathVariable String idShowtime,
                                                   @AuthenticationPrincipal AuthenticatedUser usuario) {
        return Map.of("liberadas", retenciones.liberar(idShowtime, null, usuario.getEmail()));
    }
}
