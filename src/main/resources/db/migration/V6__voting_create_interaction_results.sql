CREATE TABLE interaction_results (
    interaction_id UUID           NOT NULL,
    tenant_id      UUID           NOT NULL,
    counts         VARCHAR(65536) NOT NULL,
    winners        VARCHAR(65536) NOT NULL,
    version        INTEGER        NOT NULL,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_interaction_results PRIMARY KEY (interaction_id),
    CONSTRAINT fk_interaction_results_tenant_id FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_interaction_results_interaction_id
        FOREIGN KEY (interaction_id) REFERENCES interactions (id)
);
