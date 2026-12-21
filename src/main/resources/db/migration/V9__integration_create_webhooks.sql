CREATE TABLE webhooks (
    id                   UUID                     NOT NULL,
    tenant_id            UUID                     NOT NULL,
    url                  VARCHAR(2048)            NOT NULL,
    description          VARCHAR(200)             NOT NULL,
    signing_secret       VARCHAR(128)             NOT NULL,
    event_types          TEXT                     NOT NULL,
    enabled              BOOLEAN                  NOT NULL,
    consecutive_failures INTEGER                  NOT NULL,
    circuit_open_until   TIMESTAMP WITH TIME ZONE,
    version              INTEGER                  NOT NULL,
    created_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at           TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_webhooks PRIMARY KEY (id),
    CONSTRAINT fk_webhooks_tenant_id FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT ck_webhooks_consecutive_failures CHECK (consecutive_failures >= 0)
);

CREATE INDEX ix_webhooks_tenant_id ON webhooks (tenant_id);

CREATE TABLE webhook_deliveries (
    id               UUID                     NOT NULL,
    tenant_id        UUID                     NOT NULL,
    webhook_id       UUID                     NOT NULL,
    event_id         VARCHAR(64)              NOT NULL,
    event_type       VARCHAR(128)             NOT NULL,
    payload          TEXT                     NOT NULL,
    state            VARCHAR(20)              NOT NULL,
    attempts         INTEGER                  NOT NULL,
    next_attempt_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    last_status_code INTEGER,
    last_error       VARCHAR(500),
    delivered_at     TIMESTAMP WITH TIME ZONE,
    version          INTEGER                  NOT NULL,
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_webhook_deliveries PRIMARY KEY (id),
    CONSTRAINT fk_webhook_deliveries_tenant_id FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_webhook_deliveries_webhook_id FOREIGN KEY (webhook_id) REFERENCES webhooks (id) ON DELETE CASCADE,
    CONSTRAINT ck_webhook_deliveries_state CHECK (state IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_webhook_deliveries_attempts CHECK (attempts >= 0)
);

CREATE INDEX ix_webhook_deliveries_due ON webhook_deliveries (state, next_attempt_at);
CREATE INDEX ix_webhook_deliveries_webhook_id ON webhook_deliveries (tenant_id, webhook_id, created_at);
