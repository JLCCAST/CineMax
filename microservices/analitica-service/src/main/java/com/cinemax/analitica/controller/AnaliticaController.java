package com.cinemax.analitica.controller;

import com.cinemax.analitica.service.Filtros;
import com.cinemax.analitica.service.Reportes;
import com.cinemax.analitica.service.Tablero;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/analitica")
@RequiredArgsConstructor
@PreAuthorize("hasAuthority('VIEW_DASHBOARD')")
public class AnaliticaController {

    private final Reportes reportes;

    @GetMapping("/filtros")
    public Filtros filtros() {
        return reportes.filtros();
    }

    @GetMapping("/tablero")
    public Tablero tablero(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate desde,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate hasta,
            @RequestParam(required = false) String sede) {
        return reportes.tablero(desde, hasta, sede);
    }
}
