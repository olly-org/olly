package io.github.olly_org.olly.integration;

import java.time.Instant;
import java.util.UUID;

/** Public inspection summary of one outbound webhook delivery attempt log. */
public record WebhookDeliverySummary(
    UUID id,
    UUID webhookId,
    String eventId,
    String eventType,
    String state,
    int attempts,
    Instant nextAttemptAt,
    Integer lastStatusCode,
    String lastError,
    Instant deliveredAt,
    Instant createdAt,
    Instant updatedAt) {}
