package io.github.olly_org.olly.identity;

import java.util.UUID;

/** Verified API key credentials resolved to their owning tenant. */
public record AuthenticatedApiKey(UUID keyId, UUID tenantId, String name) {}
