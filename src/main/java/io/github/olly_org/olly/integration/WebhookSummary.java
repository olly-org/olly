package io.github.olly_org.olly.integration;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Public metadata for a registered tenant webhook. Never contains the signing secret. */
public record WebhookSummary(
    UUID id,
    String url,
    String description,
    List<String> eventTypes,
    boolean enabled,
    int consecutiveFailures,
    Instant circuitOpenUntil,
    Instant createdAt,
    Instant updatedAt) {
  public WebhookSummary {
    eventTypes = List.copyOf(eventTypes);
  }
}
