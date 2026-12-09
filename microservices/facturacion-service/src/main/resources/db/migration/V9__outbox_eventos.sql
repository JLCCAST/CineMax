-- Saga por eventos: la venta y su evento se guardan en la misma transacción
-- (patrón outbox) y PublicadorOutbox los manda después a RabbitMQ.

-- Identifica la compra en los eventos, también cuando la venta se deshace y no
-- queda id_transaction. Las ventas anteriores a esta migración no lo tienen.
ALTER TABLE sale_transaction ADD COLUMN id_compra UUID;
ALTER TABLE sale_transaction ADD CONSTRAINT uq_sale_transaction_id_compra UNIQUE (id_compra);

CREATE TABLE outbox_evento (
    id_evento          UUID         PRIMARY KEY,
    tipo               VARCHAR(40)  NOT NULL,
    clave_enrutamiento VARCHAR(60)  NOT NULL,
    id_compra          UUID         NOT NULL,
    carga              JSONB        NOT NULL,
    -- PENDIENTE: falta publicarlo. PUBLICADO: RabbitMQ lo confirmó.
    -- FALLIDO: se agotaron los intentos; queda en el log para revisarlo a mano.
    estado             VARCHAR(12)  NOT NULL DEFAULT 'PENDIENTE',
    creado_en          TIMESTAMPTZ  NOT NULL,
    proximo_intento    TIMESTAMPTZ  NOT NULL,
    publicado_en       TIMESTAMPTZ,
    intentos           INTEGER      NOT NULL DEFAULT 0,
    ultimo_error       VARCHAR(500),
    CONSTRAINT ck_outbox_evento_estado CHECK (estado IN ('PENDIENTE', 'PUBLICADO', 'FALLIDO'))
);

-- El publicador solo busca los pendientes cuyo turno ya llegó.
CREATE INDEX ix_outbox_evento_pendientes ON outbox_evento (proximo_intento)
    WHERE estado = 'PENDIENTE';

CREATE INDEX ix_outbox_evento_compra ON outbox_evento (id_compra);
