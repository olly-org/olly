package io.github.olly_org.olly.session;

import java.time.Instant;
import java.util.UUID;

/** Published once an interaction closes. Only votes received at or before closedAt count. */
public record InteractionClosed(UUID interactionId, UUID tenantId, Instant closedAt) {}
