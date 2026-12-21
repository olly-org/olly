package io.github.olly_org.olly.integration;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Version;
import org.springframework.data.relational.core.mapping.Table;

@Table("webhook_deliveries")
class WebhookDelivery {
  private static final int MAX_ERROR_LENGTH = 500;

  @Id private final UUID id;
  private final UUID tenantId;
  private final UUID webhookId;
  private final String eventId;
  private final String eventType;
  private final String payload;
  private State state;
  private int attempts;
  private Instant nextAttemptAt;
  private Integer lastStatusCode;
  private String lastError;
  private Instant deliveredAt;
  @Version private Integer version;
  @CreatedDate private Instant createdAt;
  @LastModifiedDate private Instant updatedAt;

  @PersistenceCreator
  WebhookDelivery(
      UUID id,
      UUID tenantId,
      UUID webhookId,
      String eventId,
      String eventType,
      String payload,
      State state,
      int attempts,
      Instant nextAttemptAt,
      Integer lastStatusCode,
      String lastError,
      Instant deliveredAt,
      Integer version,
      Instant createdAt,
      Instant updatedAt) {
    this.id = id;
    this.tenantId = tenantId;
    this.webhookId = webhookId;
    this.eventId = eventId;
    this.eventType = eventType;
    this.payload = payload;
    this.state = state;
    this.attempts = attempts;
    this.nextAttemptAt = nextAttemptAt;
    this.lastStatusCode = lastStatusCode;
    this.lastError = lastError;
    this.deliveredAt = deliveredAt;
    this.version = version;
    this.createdAt = createdAt;
    this.updatedAt = updatedAt;
  }

  static WebhookDelivery pending(
      UUID id,
      UUID tenantId,
      UUID webhookId,
      String eventId,
      String eventType,
      String payload,
      Instant nextAttemptAt) {
    return new WebhookDelivery(
        id,
        tenantId,
        webhookId,
        eventId,
        eventType,
        payload,
        State.PENDING,
        0,
        nextAttemptAt,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  void markDelivered(int statusCode, Instant now) {
    this.attempts++;
    this.state = State.DELIVERED;
    this.lastStatusCode = statusCode;
    this.lastError = null;
    this.deliveredAt = now;
  }

  void recordAttemptFailure(Integer statusCode, String error, int maxAttempts, Instant retryAt) {
    this.attempts++;
    this.lastStatusCode = statusCode;
    this.lastError = truncate(error);
    if (this.attempts >= maxAttempts) {
      this.state = State.FAILED;
    } else {
      this.state = State.PENDING;
      this.nextAttemptAt = retryAt;
    }
  }

  void defer(Instant until, String reason) {
    this.state = State.PENDING;
    this.nextAttemptAt = until;
    this.lastError = truncate(reason);
  }

  void markFailedWithoutAttempt(String reason) {
    this.state = State.FAILED;
    this.lastError = truncate(reason);
  }

  WebhookDeliverySummary toSummary() {
    return new WebhookDeliverySummary(
        id,
        webhookId,
        eventId,
        eventType,
        state.name(),
        attempts,
        nextAttemptAt,
        lastStatusCode,
        lastError,
        deliveredAt,
        createdAt,
        updatedAt);
  }

  UUID getId() {
    return id;
  }

  UUID getTenantId() {
    return tenantId;
  }

  UUID getWebhookId() {
    return webhookId;
  }

  String getEventId() {
    return eventId;
  }

  String getEventType() {
    return eventType;
  }

  String getPayload() {
    return payload;
  }

  State getState() {
    return state;
  }

  int getAttempts() {
    return attempts;
  }

  Instant getNextAttemptAt() {
    return nextAttemptAt;
  }

  private static String truncate(String message) {
    if (message == null) {
      return null;
    }
    return message.length() <= MAX_ERROR_LENGTH ? message : message.substring(0, MAX_ERROR_LENGTH);
  }

  enum State {
    PENDING,
    DELIVERED,
    FAILED
  }
}
