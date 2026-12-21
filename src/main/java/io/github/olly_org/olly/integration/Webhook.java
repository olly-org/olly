package io.github.olly_org.olly.integration;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Version;
import org.springframework.data.relational.core.mapping.Table;

@Table("webhooks")
class Webhook {
  static final int MAX_DESCRIPTION_LENGTH = 200;

  @Id private final UUID id;
  private final UUID tenantId;
  private String url;
  private String description;
  private final String signingSecret;
  private String eventTypes;
  private boolean enabled;
  private int consecutiveFailures;
  private Instant circuitOpenUntil;
  @Version private Integer version;
  @CreatedDate private Instant createdAt;
  @LastModifiedDate private Instant updatedAt;

  @PersistenceCreator
  Webhook(
      UUID id,
      UUID tenantId,
      String url,
      String description,
      String signingSecret,
      String eventTypes,
      boolean enabled,
      int consecutiveFailures,
      Instant circuitOpenUntil,
      Integer version,
      Instant createdAt,
      Instant updatedAt) {
    this.id = id;
    this.tenantId = tenantId;
    this.url = url;
    this.description = description;
    this.signingSecret = signingSecret;
    this.eventTypes = eventTypes;
    this.enabled = enabled;
    this.consecutiveFailures = consecutiveFailures;
    this.circuitOpenUntil = circuitOpenUntil;
    this.version = version;
    this.createdAt = createdAt;
    this.updatedAt = updatedAt;
  }

  static Webhook create(
      UUID id,
      UUID tenantId,
      String url,
      String description,
      String signingSecret,
      String eventTypesJson) {
    return new Webhook(
        id,
        tenantId,
        url,
        normalizeDescription(description),
        signingSecret,
        eventTypesJson,
        true,
        0,
        null,
        null,
        null,
        null);
  }

  void update(String newUrl, String newDescription, String newEventTypesJson, Boolean newEnabled) {
    if (newUrl != null) {
      this.url = newUrl;
    }
    if (newDescription != null) {
      this.description = normalizeDescription(newDescription);
    }
    if (newEventTypesJson != null) {
      this.eventTypes = newEventTypesJson;
    }
    if (newEnabled != null) {
      this.enabled = newEnabled;
      if (newEnabled) {
        this.consecutiveFailures = 0;
        this.circuitOpenUntil = null;
      }
    }
  }

  void recordSuccess() {
    this.consecutiveFailures = 0;
    this.circuitOpenUntil = null;
  }

  void recordFailure(int threshold, Instant openUntil) {
    this.consecutiveFailures++;
    if (this.consecutiveFailures >= threshold) {
      this.circuitOpenUntil = openUntil;
    }
  }

  boolean isCircuitOpen(Instant now) {
    return circuitOpenUntil != null && now.isBefore(circuitOpenUntil);
  }

  UUID getId() {
    return id;
  }

  UUID getTenantId() {
    return tenantId;
  }

  String getUrl() {
    return url;
  }

  String getDescription() {
    return description;
  }

  String getSigningSecret() {
    return signingSecret;
  }

  String getEventTypes() {
    return eventTypes;
  }

  boolean isEnabled() {
    return enabled;
  }

  int getConsecutiveFailures() {
    return consecutiveFailures;
  }

  Instant getCircuitOpenUntil() {
    return circuitOpenUntil;
  }

  Instant getCreatedAt() {
    return createdAt;
  }

  Instant getUpdatedAt() {
    return updatedAt;
  }

  private static String normalizeDescription(String raw) {
    if (raw == null) {
      return "";
    }
    String trimmed = raw.strip();
    if (trimmed.length() > MAX_DESCRIPTION_LENGTH) {
      throw new IllegalArgumentException(
          "Webhook description must be at most " + MAX_DESCRIPTION_LENGTH + " characters.");
    }
    return trimmed;
  }
}
