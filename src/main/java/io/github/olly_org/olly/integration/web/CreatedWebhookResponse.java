package io.github.olly_org.olly.integration.web;

import io.github.olly_org.olly.integration.CreatedWebhook;
import io.github.olly_org.olly.integration.WebhookSummary;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

record CreatedWebhookResponse(
    UUID id,
    String url,
    String description,
    List<String> eventTypes,
    boolean enabled,
    int consecutiveFailures,
    Instant circuitOpenUntil,
    Instant createdAt,
    Instant updatedAt,
    String signingSecret) {
  static CreatedWebhookResponse from(CreatedWebhook created) {
    WebhookSummary webhook = created.webhook();
    return new CreatedWebhookResponse(
        webhook.id(),
        webhook.url(),
        webhook.description(),
        webhook.eventTypes(),
        webhook.enabled(),
        webhook.consecutiveFailures(),
        webhook.circuitOpenUntil(),
        webhook.createdAt(),
        webhook.updatedAt(),
        created.signingSecret());
  }
}
