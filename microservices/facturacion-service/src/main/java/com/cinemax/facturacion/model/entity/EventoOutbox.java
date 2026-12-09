package com.cinemax.facturacion.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** Un evento por publicar en RabbitMQ (ver V9__outbox_eventos.sql y PublicadorOutbox). */
@Entity
@Table(name = "outbox_evento")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EventoOutbox {

    public enum Estado { PENDIENTE, PUBLICADO, FALLIDO }

    @Id
    @Column(name = "id_evento")
    private UUID idEvento;

    @Column(nullable = false, length = 40)
    private String tipo;

    @Column(name = "clave_enrutamiento", nullable = false, length = 60)
    private String claveEnrutamiento;

    @Column(name = "id_compra", nullable = false)
    private UUID idCompra;

    // El JSON del evento, tal como sale hacia RabbitMQ.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String carga;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Estado estado;

    @Column(name = "creado_en", nullable = false)
    private Instant creadoEn;

    @Column(name = "proximo_intento", nullable = false)
    private Instant proximoIntento;

    @Column(name = "publicado_en")
    private Instant publicadoEn;

    @Column(nullable = false)
    private int intentos;

    @Column(name = "ultimo_error", length = 500)
    private String ultimoError;
}
