package com.cinemax.analitica.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Consultas a las vistas semantic del warehouse (las mismas que usa el agente de
 * cinemax-analytics). Las ventas se filtran por fecha de compra; la ocupación,
 * por fecha de la función.
 */
@Repository
@RequiredArgsConstructor
public class Warehouse {

    private static final String SEDE = "(cast(:sede as text) is null or sede = :sede)";
    private static final String VENTAS = "fecha_venta between :desde and :hasta and " + SEDE;
    private static final String FUNCIONES = "fecha_funcion between :desde and :hasta and " + SEDE;
    private static final int TOP = 10;

    private final NamedParameterJdbcTemplate jdbc;

    public Filtros filtros() {
        MapSqlParameterSource sinParametros = new MapSqlParameterSource();
        LocalDate[] rango = jdbc.queryForObject(
                "select min(fecha_venta), max(fecha_venta) from semantic.vw_ventas", sinParametros,
                (rs, i) -> new LocalDate[]{rs.getObject(1, LocalDate.class), rs.getObject(2, LocalDate.class)});
        List<String> sedes = jdbc.queryForList(
                "select distinct sede from semantic.vw_ventas order by sede", sinParametros, String.class);
        return new Filtros(rango[0], rango[1], sedes, ultimaCarga());
    }

    public Tablero tablero(LocalDate desde, LocalDate hasta, String sede) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("desde", desde)
                .addValue("hasta", hasta)
                .addValue("sede", sede)
                .addValue("top", TOP);
        return new Tablero(desde, hasta, sede, ultimaCarga(), resumen(p),
                jdbc.query("""
                        select fecha_venta, count(*) as compras, sum(total) as ingresos
                        from semantic.vw_ventas where %s
                        group by fecha_venta order by fecha_venta""".formatted(VENTAS), p,
                        (rs, i) -> new Tablero.PorDia(rs.getObject("fecha_venta", LocalDate.class),
                                rs.getLong("compras"), soles(rs.getBigDecimal("ingresos")))),
                jdbc.query("""
                        select pelicula as nombre, count(*) as cantidad, sum(ingreso_neto) as importe
                        from semantic.vw_entradas where %s
                        group by pelicula order by cantidad desc, importe desc limit :top""".formatted(VENTAS),
                        p, FILA),
                jdbc.query("""
                        select sede as nombre, count(*) as cantidad, sum(total) as importe
                        from semantic.vw_ventas where %s
                        group by sede order by importe desc""".formatted(VENTAS), p, FILA),
                jdbc.query("""
                        select franja, count(*) as funciones, sum(vendidas) as vendidas, sum(capacidad) as capacidad
                        from semantic.vw_ocupacion_funcion where %s and estado = 'Programada'
                        group by franja order by min(hora_funcion)""".formatted(FUNCIONES), p,
                        (rs, i) -> new Tablero.Franja(rs.getString("franja"), rs.getLong("funciones"),
                                rs.getLong("vendidas"), rs.getLong("capacidad"),
                                proporcion(rs.getLong("vendidas"), rs.getLong("capacidad")))),
                jdbc.query("""
                        select producto as nombre, sum(cantidad) as cantidad, sum(importe_neto) as importe
                        from semantic.vw_confiteria where %s
                        group by producto order by cantidad desc, importe desc limit :top""".formatted(VENTAS),
                        p, FILA),
                jdbc.query("""
                        select promocion as nombre, count(*) as cantidad, sum(descuento) as importe
                        from semantic.vw_ventas where %s and descuento > 0
                        group by promocion order by cantidad desc""".formatted(VENTAS), p, FILA),
                jdbc.query("""
                        select metodo_pago as nombre, count(*) as cantidad, sum(total) as importe
                        from semantic.vw_ventas where %s
                        group by metodo_pago order by cantidad desc""".formatted(VENTAS), p, FILA));
    }

    private Tablero.Resumen resumen(MapSqlParameterSource p) {
        BigDecimal confiteria = jdbc.queryForObject(
                "select coalesce(sum(importe_neto), 0) from semantic.vw_confiteria where " + VENTAS, p,
                BigDecimal.class);
        long[] ocupacion = jdbc.queryForObject("""
                select coalesce(sum(vendidas), 0), coalesce(sum(capacidad), 0)
                from semantic.vw_ocupacion_funcion where %s and estado = 'Programada'""".formatted(FUNCIONES), p,
                (rs, i) -> new long[]{rs.getLong(1), rs.getLong(2)});
        return jdbc.queryForObject("""
                select count(*) as compras, coalesce(sum(total), 0) as ingresos,
                       coalesce(avg(total), 0) as ticket, coalesce(sum(n_entradas), 0) as entradas,
                       coalesce(sum(descuento), 0) as descuentos
                from semantic.vw_ventas where %s""".formatted(VENTAS), p,
                (rs, i) -> new Tablero.Resumen(rs.getLong("compras"), soles(rs.getBigDecimal("ingresos")),
                        soles(rs.getBigDecimal("ticket")), rs.getLong("entradas"),
                        soles(rs.getBigDecimal("descuentos")), soles(confiteria),
                        proporcion(ocupacion[0], ocupacion[1])));
    }

    private Instant ultimaCarga() {
        return jdbc.queryForObject("select ultima_carga from semantic.vw_ultima_carga",
                new MapSqlParameterSource(), (rs, i) -> {
                    OffsetDateTime carga = rs.getObject(1, OffsetDateTime.class);
                    return carga == null ? null : carga.toInstant();
                });
    }

    private static final RowMapper<Tablero.Fila> FILA = (rs, i) -> new Tablero.Fila(
            rs.getString("nombre"), rs.getLong("cantidad"), soles(rs.getBigDecimal("importe")));

    static BigDecimal soles(BigDecimal monto) {
        return (monto == null ? BigDecimal.ZERO : monto).setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal proporcion(long parte, long total) {
        return total == 0 ? BigDecimal.ZERO
                : BigDecimal.valueOf(parte).divide(BigDecimal.valueOf(total), 4, RoundingMode.HALF_UP);
    }
}
