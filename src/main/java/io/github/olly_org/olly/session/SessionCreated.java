package io.github.olly_org.olly.session;

import java.time.Instant;
import java.util.UUID;

/** Published once a new session has been created. */
public record SessionCreated(
    UUID sessionId, UUID tenantId, SessionKind kind, String joinCode, Instant createdAt) {}
