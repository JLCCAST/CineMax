-- Correos de compra por enviar (patrón inbox): cada VentaConfirmada se guarda
-- una sola vez por id_compra y EnviadorDeCorreos la manda después por SMTP.

CREATE TABLE correo_compra (
    id_compra        UUID         PRIMARY KEY,
    id_evento        UUID         NOT NULL,
    email            VARCHAR(150) NOT NULL,
    carga            JSONB        NOT NULL,
    -- PENDIENTE: falta enviarlo. ENVIADO: el servidor SMTP lo aceptó.
    -- FALLIDO: se agotaron los intentos o el correo no se pudo armar.
    estado           VARCHAR(12)  NOT NULL DEFAULT 'PENDIENTE',
    recibido_en      TIMESTAMPTZ  NOT NULL,
    proximo_intento  TIMESTAMPTZ  NOT NULL,
    enviado_en       TIMESTAMPTZ,
    intentos         INTEGER      NOT NULL DEFAULT 0,
    ultimo_error     VARCHAR(500),
    CONSTRAINT ck_correo_compra_estado CHECK (estado IN ('PENDIENTE', 'ENVIADO', 'FALLIDO'))
);

CREATE INDEX ix_correo_compra_pendientes ON correo_compra (proximo_intento)
    WHERE estado = 'PENDIENTE';
