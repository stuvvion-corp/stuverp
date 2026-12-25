-- Conexión con STUVVION Facturación: la clave de API (cifrada) con la que se traen las facturas emitidas a cuentas por cobrar.
CREATE TABLE IF NOT EXISTS einvoicing_links (
    tenant_id      UUID PRIMARY KEY,
    api_key        TEXT        NOT NULL,
    connected_on   DATE        NOT NULL,
    synced_through DATE,
    last_attempt   TIMESTAMPTZ,
    last_error     VARCHAR(500),
    connected_by   UUID        NOT NULL
);
