package com.cinemax.facturacion.controller;

import com.cinemax.facturacion.repository.SaleTicketDetailRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Operaciones que solo usan otros servicios. El gateway no enruta /internal/**
 * y ServiceAccessFilter exige el token de servicio.
 */
@RestController
@RequestMapping("/internal/showtimes")
@RequiredArgsConstructor
public class InternalVentasController {

    public record VentasDeFuncion(long entradasVendidas) {
    }

    private final SaleTicketDetailRepository tickets;

    // Llamado por cartelera antes de borrar una función o cambiarla de sala. Su
    // contador soldSeats se actualiza por eventos y puede ir un poco atrasado;
    // esta cuenta sale de las ventas mismas.
    // Llamado por reservas la primera vez que arma el mapa de una función: las
    // butacas vendidas antes de que existiera reservas o que Redis haya perdido.
    @GetMapping("/{idShowtime}/butacas-vendidas")
    public List<Integer> butacasVendidas(@PathVariable String idShowtime) {
        return tickets.findIdSeatsByIdShowtime(idShowtime);
    }

    @GetMapping("/{idShowtime}/ventas")
    public VentasDeFuncion ventas(@PathVariable String idShowtime) {
        return new VentasDeFuncion(tickets.countByIdShowtime(idShowtime));
    }
}
