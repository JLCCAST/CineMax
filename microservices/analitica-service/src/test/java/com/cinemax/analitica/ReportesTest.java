package com.cinemax.analitica;

import com.cinemax.analitica.service.Filtros;
import com.cinemax.analitica.service.Reportes;
import com.cinemax.analitica.service.Warehouse;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReportesTest {

    private static final LocalDate HOY = LocalDate.of(2026, 12, 16);

    private final Warehouse warehouse = mock(Warehouse.class);
    private final Reportes reportes = new Reportes(warehouse,
            Clock.fixed(Instant.parse("2026-12-16T15:00:00Z"), ZoneId.of("America/Lima")));

    @Test
    void sin_fechas_toma_todo_lo_que_hay_en_el_warehouse() {
        when(warehouse.filtros()).thenReturn(new Filtros(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 15),
                List.of("CineMax Miraflores"), Instant.now()));

        reportes.tablero(null, null, " ");

        verify(warehouse).tablero(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 15), null);
    }

    @Test
    void con_el_warehouse_vacio_usa_el_dia_de_hoy() {
        when(warehouse.filtros()).thenReturn(new Filtros(null, null, List.of(), null));

        reportes.tablero(null, null, "CineMax Miraflores");

        verify(warehouse).tablero(HOY, HOY, "CineMax Miraflores");
    }

    @Test
    void un_rango_al_reves_responde_400_sin_consultar() {
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> reportes.tablero(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 1), null));

        assertThat(error.getStatusCode().value()).isEqualTo(400);
        verifyNoInteractions(warehouse);
    }

    @Test
    void sin_conexion_al_warehouse_responde_503() {
        when(warehouse.filtros()).thenThrow(new CannotGetJdbcConnectionException("sin conexión"));

        ResponseStatusException error = assertThrows(ResponseStatusException.class, reportes::filtros);

        assertThat(error.getStatusCode().value()).isEqualTo(503);
        assertThat(error.getReason()).isEqualTo("El warehouse no está disponible.");
    }

    @Test
    void un_warehouse_sin_las_vistas_responde_503_con_otro_mensaje() {
        when(warehouse.tablero(any(), any(), any())).thenThrow(
                new BadSqlGrammarException("tablero", "select 1", new SQLException("relation does not exist")));

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> reportes.tablero(HOY, HOY, null));

        assertThat(error.getStatusCode().value()).isEqualTo(503);
        assertThat(error.getReason()).isEqualTo("El warehouse todavía no tiene los datos de CineMax.");
    }
}
