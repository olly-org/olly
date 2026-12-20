package io.github.olly_org.olly.identity.web;

import io.github.olly_org.olly.identity.ApiKeySummary;
import java.time.Instant;
import java.util.UUID;

record ApiKeyResponse(
    UUID id, String name, String keyPrefix, Instant createdAt, Instant revokedAt) {
  static ApiKeyResponse from(ApiKeySummary key) {
    return new ApiKeyResponse(
        key.id(), key.name(), key.keyPrefix(), key.createdAt(), key.revokedAt());
  }
}
