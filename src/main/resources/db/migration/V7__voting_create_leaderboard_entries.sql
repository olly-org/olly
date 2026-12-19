CREATE TABLE leaderboard_entries (
    id              UUID    NOT NULL,
    tenant_id       UUID    NOT NULL,
    session_id      UUID    NOT NULL,
    participant_id  UUID    NOT NULL,
    score           BIGINT  NOT NULL,
    version         INTEGER NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT pk_leaderboard_entries PRIMARY KEY (id),
    CONSTRAINT fk_leaderboard_entries_tenant_id FOREIGN KEY (tenant_id) REFERENCES tenants (id),
    CONSTRAINT fk_leaderboard_entries_session_id FOREIGN KEY (session_id) REFERENCES sessions (id),
    CONSTRAINT uq_leaderboard_entries_tenant_id_session_id_participant_id
        UNIQUE (tenant_id, session_id, participant_id),
    CONSTRAINT ck_leaderboard_entries_score CHECK (score >= 0)
);

CREATE INDEX ix_leaderboard_entries_tenant_id_session_id_score
    ON leaderboard_entries (tenant_id, session_id, score DESC);
