package com.cinemax.notificaciones.bandeja;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface CorreoDeCompraRepository extends JpaRepository<CorreoDeCompra, UUID> {

    // Devuelve 0 si la compra ya estaba: el evento llegó repetido. Con ON CONFLICT
    // tampoco hay carrera entre dos réplicas que reciben el mismo evento.
    @Modifying
    @Query(value = """
            INSERT INTO correo_compra (id_compra, id_evento, email, carga, estado, recibido_en, proximo_intento, intentos)
            VALUES (:idCompra, :idEvento, :email, CAST(:carga AS jsonb), 'PENDIENTE', :ahora, :ahora, 0)
            ON CONFLICT (id_compra) DO NOTHING""", nativeQuery = true)
    int registrar(@Param("idCompra") UUID idCompra, @Param("idEvento") UUID idEvento, @Param("email") String email,
                  @Param("carga") String carga, @Param("ahora") Instant ahora);

    // SKIP LOCKED: con varias réplicas, cada una toma correos distintos.
    @Query(value = """
            SELECT * FROM correo_compra
            WHERE estado = 'PENDIENTE' AND proximo_intento <= :ahora
            ORDER BY recibido_en
            LIMIT :limite
            FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    List<CorreoDeCompra> tomarPendientes(@Param("ahora") Instant ahora, @Param("limite") int limite);
}
