CREATE TABLE interactions (
    id          UUID           NOT NULL,
    tenant_id   UUID           NOT NULL,
    session_id  UUID           NOT NULL,
    kind        VARCHAR(64)    NOT NULL,
    definition  VARCHAR(65536) NOT NULL,
    state       VARCHAR(16)    NOT NULL,
    version     INTEGER        NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    opened_at   TIMESTAMP WITH TIME ZONE,
    closed_at   TIMESTAMP WITH TIME ZONE,
    CONSTRAINT pk_interactions PRIMARY KEY (id),
    CONSTRAINT fk_interactions_tenant_id FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_interactions_session_id FOREIGN KEY (session_id) REFERENCES sessions (id),
    CONSTRAINT ck_interactions_state CHECK (state IN ('DRAFT', 'OPEN', 'CLOSED'))
);

CREATE INDEX ix_interactions_tenant_id_session_id ON interactions (tenant_id, session_id);
