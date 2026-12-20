package io.github.olly_org.olly.identity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Version;
import org.springframework.data.relational.core.mapping.Table;

/** A tenant-scoped API key stored only as its visible prefix and SHA-256 hash. */
@Table("api_keys")
class ApiKey {
  static final int MAX_NAME_LENGTH = 100;

  @Id private final UUID id;
  private final UUID tenantId;
  private final String name;
  private final String keyPrefix;
  private final String keyHash;
  private Instant revokedAt;
  private Instant lastUsedAt;
  @Version private Integer version;
  @CreatedDate private Instant createdAt;
  @LastModifiedDate private Instant updatedAt;

  @PersistenceCreator
  ApiKey(
      UUID id,
      UUID tenantId,
      String name,
      String keyPrefix,
      String keyHash,
      Instant revokedAt,
      Instant lastUsedAt,
      Integer version,
      Instant createdAt,
      Instant updatedAt) {
    this.id = Objects.requireNonNull(id, "id");
    this.tenantId = Objects.requireNonNull(tenantId, "tenantId");
    this.name = validateName(name);
    this.keyPrefix = Objects.requireNonNull(keyPrefix, "keyPrefix");
    this.keyHash = Objects.requireNonNull(keyHash, "keyHash");
    this.revokedAt = revokedAt;
    this.lastUsedAt = lastUsedAt;
    this.version = version;
    this.createdAt = createdAt;
    this.updatedAt = updatedAt;
  }

  static ApiKey create(UUID id, UUID tenantId, String name, String keyPrefix, String keyHash) {
    return new ApiKey(id, tenantId, name, keyPrefix, keyHash, null, null, null, null, null);
  }

  void revoke(Instant now) {
    if (revokedAt != null) {
      throw new ApiKeyStateException("API key " + id + " is already revoked.");
    }
    this.revokedAt = Objects.requireNonNull(now, "now");
  }

  boolean isRevoked() {
    return revokedAt != null;
  }

  UUID getId() {
    return id;
  }

  UUID getTenantId() {
    return tenantId;
  }

  String getName() {
    return name;
  }

  String getKeyPrefix() {
    return keyPrefix;
  }

  String getKeyHash() {
    return keyHash;
  }

  Instant getRevokedAt() {
    return revokedAt;
  }

  Instant getLastUsedAt() {
    return lastUsedAt;
  }

  Instant getCreatedAt() {
    return createdAt;
  }

  ApiKeySummary toSummary() {
    return new ApiKeySummary(id, tenantId, name, keyPrefix, createdAt, revokedAt);
  }

  private static String validateName(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException("API key name must not be blank.");
    }
    String trimmed = raw.strip();
    if (trimmed.length() > MAX_NAME_LENGTH) {
      throw new IllegalArgumentException(
          "API key name can be at most " + MAX_NAME_LENGTH + " characters.");
    }
    return trimmed;
  }
}
