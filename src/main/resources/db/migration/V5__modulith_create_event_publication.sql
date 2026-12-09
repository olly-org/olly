-- Spring Modulith's event publication registry (v2 schema), which records events between modules
-- until each listener completes. Spring Modulith owns this table, so it has no tenant_id and keeps
-- its own column names. Copied from spring-modulith-events-jdbc 2.1.1's H2 and PostgreSQL schemas
-- in a form that runs on both.
CREATE TABLE event_publication (
    id UUID NOT NULL,
    listener_id VARCHAR(512) NOT NULL,
    event_type VARCHAR(512) NOT NULL,
    serialized_event VARCHAR(4000) NOT NULL,
    publication_date TIMESTAMP WITH TIME ZONE NOT NULL,
    completion_date TIMESTAMP WITH TIME ZONE,
    status VARCHAR(20),
    completion_attempts INTEGER,
    last_resubmission_date TIMESTAMP WITH TIME ZONE,
    CONSTRAINT pk_event_publication PRIMARY KEY (id)
);

CREATE INDEX ix_event_publication_listener_id_serialized_event
    ON event_publication (listener_id, serialized_event);
CREATE INDEX ix_event_publication_completion_date ON event_publication (completion_date);
