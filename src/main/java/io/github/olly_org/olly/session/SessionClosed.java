package io.github.olly_org.olly.session;

import java.time.Instant;
import java.util.UUID;

/** Published once a session transitions to closed. */
public record SessionClosed(UUID sessionId, UUID tenantId, SessionKind kind, Instant closedAt) {}
