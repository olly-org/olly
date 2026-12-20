package io.github.olly_org.olly.identity;

import java.time.Instant;
import java.util.UUID;

/** Public metadata for an API key; never contains the secret or its hash. */
public record ApiKeySummary(
    UUID id, UUID tenantId, String name, String keyPrefix, Instant createdAt, Instant revokedAt) {}
