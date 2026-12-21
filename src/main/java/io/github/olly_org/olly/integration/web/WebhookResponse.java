package io.github.olly_org.olly.integration.web;

import io.github.olly_org.olly.integration.WebhookSummary;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

record WebhookResponse(
    UUID id,
    String url,
    String description,
    List<String> eventTypes,
    boolean enabled,
    int consecutiveFailures,
    Instant circuitOpenUntil,
    Instant createdAt,
    Instant updatedAt) {
  static WebhookResponse from(WebhookSummary webhook) {
    return new WebhookResponse(
        webhook.id(),
        webhook.url(),
        webhook.description(),
        webhook.eventTypes(),
        webhook.enabled(),
        webhook.consecutiveFailures(),
        webhook.circuitOpenUntil(),
        webhook.createdAt(),
        webhook.updatedAt());
  }
}
