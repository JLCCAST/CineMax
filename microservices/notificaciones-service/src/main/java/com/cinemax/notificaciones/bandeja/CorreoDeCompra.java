package com.cinemax.notificaciones.bandeja;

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

/** El correo de una compra (ver V1__correos_de_compra.sql y EnviadorDeCorreos). */
@Entity
@Table(name = "correo_compra")
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CorreoDeCompra {

    public enum Estado { PENDIENTE, ENVIADO, FALLIDO }

    @Id
    @Column(name = "id_compra")
    private UUID idCompra;

    @Column(name = "id_evento", nullable = false)
    private UUID idEvento;

    @Column(nullable = false, length = 150)
    private String email;

    // La VentaConfirmada tal como llegó.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String carga;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 12)
    private Estado estado;

    @Column(name = "recibido_en", nullable = false)
    private Instant recibidoEn;

    @Column(name = "proximo_intento", nullable = false)
    private Instant proximoIntento;

    @Column(name = "enviado_en")
    private Instant enviadoEn;

    @Column(nullable = false)
    private int intentos;

    @Column(name = "ultimo_error", length = 500)
    private String ultimoError;
}
