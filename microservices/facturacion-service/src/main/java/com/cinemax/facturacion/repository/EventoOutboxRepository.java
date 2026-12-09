package com.cinemax.facturacion.repository;

import com.cinemax.facturacion.model.entity.EventoOutbox;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface EventoOutboxRepository extends JpaRepository<EventoOutbox, UUID> {

    // SKIP LOCKED: si hay varias réplicas de facturación, cada una toma filas
    // distintas y ninguna espera a la otra.
    @Query(value = """
            SELECT * FROM outbox_evento
            WHERE estado = 'PENDIENTE' AND proximo_intento <= :ahora
            ORDER BY creado_en
            LIMIT :limite
            FOR UPDATE SKIP LOCKED""", nativeQuery = true)
    List<EventoOutbox> tomarPendientes(@Param("ahora") Instant ahora, @Param("limite") int limite);
}
