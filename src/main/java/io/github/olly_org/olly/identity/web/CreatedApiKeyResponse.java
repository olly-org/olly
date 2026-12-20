package io.github.olly_org.olly.identity.web;

import io.github.olly_org.olly.identity.CreatedApiKey;
import java.time.Instant;
import java.util.UUID;

record CreatedApiKeyResponse(
    UUID id,
    String name,
    String keyPrefix,
    Instant createdAt,
    Instant revokedAt,
    String secretKey) {
  static CreatedApiKeyResponse from(CreatedApiKey created) {
    var key = created.key();
    return new CreatedApiKeyResponse(
        key.id(),
        key.name(),
        key.keyPrefix(),
        key.createdAt(),
        key.revokedAt(),
        created.secretKey());
  }
}
