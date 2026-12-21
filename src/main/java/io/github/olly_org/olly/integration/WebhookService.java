package io.github.olly_org.olly.integration;

import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.identity.TenantContext;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Manages tenant-scoped webhook subscriptions with SSRF validation and HMAC signing secrets. */
@Service
public class WebhookService {
  private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};

  private final WebhookRepository webhooks;
  private final WebhookDeliveryRepository deliveries;
  private final WebhookUrlValidator urlValidator;
  private final TenantContext tenants;
  private final JsonMapper json;

  WebhookService(
      WebhookRepository webhooks,
      WebhookDeliveryRepository deliveries,
      WebhookUrlValidator urlValidator,
      TenantContext tenants,
      JsonMapper json) {
    this.webhooks = webhooks;
    this.deliveries = deliveries;
    this.urlValidator = urlValidator;
    this.tenants = tenants;
    this.json = json;
  }

  /** Creates a webhook in the current tenant and returns its signing secret once. */
  public CreatedWebhook create(String url, String description, List<String> eventTypes) {
    URI validatedUrl = urlValidator.validate(url);
    List<String> normalizedEvents = normalizeEventTypes(eventTypes);
    String secret = WebhookSigner.generateSecret();
    Webhook saved =
        webhooks.save(
            Webhook.create(
                Ids.newId(),
                tenants.currentTenantId(),
                validatedUrl.toString(),
                description,
                secret,
                json.writeValueAsString(normalizedEvents)));
    return new CreatedWebhook(toSummary(saved), secret);
  }

  /** Lists webhooks belonging to the current tenant, oldest first. */
  public List<WebhookSummary> list() {
    return webhooks.findByTenantIdOrderByCreatedAtAscIdAsc(tenants.currentTenantId()).stream()
        .map(this::toSummary)
        .toList();
  }

  /** Finds one webhook in the current tenant. */
  public Optional<WebhookSummary> find(UUID id) {
    return webhooks.findByTenantIdAndId(tenants.currentTenantId(), id).map(this::toSummary);
  }

  /** Updates any non-null fields on a webhook in the current tenant. */
  public WebhookSummary update(
      UUID id, String url, String description, List<String> eventTypes, Boolean enabled) {
    Webhook webhook =
        webhooks
            .findByTenantIdAndId(tenants.currentTenantId(), id)
            .orElseThrow(() -> new WebhookNotFoundException(id));
    String validatedUrl = url == null ? null : urlValidator.validate(url).toString();
    String serializedEvents =
        eventTypes == null ? null : json.writeValueAsString(normalizeEventTypes(eventTypes));
    webhook.update(validatedUrl, description, serializedEvents, enabled);
    return toSummary(webhooks.save(webhook));
  }

  /** Deletes a webhook (and cascades its delivery history) in the current tenant. */
  public void delete(UUID id) {
    Webhook webhook =
        webhooks
            .findByTenantIdAndId(tenants.currentTenantId(), id)
            .orElseThrow(() -> new WebhookNotFoundException(id));
    webhooks.delete(webhook);
  }

  /** Lists up to 100 most recent deliveries for a webhook in the current tenant, newest first. */
  public List<WebhookDeliverySummary> listDeliveries(UUID webhookId) {
    UUID tenantId = tenants.currentTenantId();
    webhooks
        .findByTenantIdAndId(tenantId, webhookId)
        .orElseThrow(() -> new WebhookNotFoundException(webhookId));
    return deliveries
        .findTop100ByTenantIdAndWebhookIdOrderByCreatedAtDescIdDesc(tenantId, webhookId)
        .stream()
        .map(WebhookDelivery::toSummary)
        .toList();
  }

  List<String> parseEventTypes(Webhook webhook) {
    return json.readValue(webhook.getEventTypes(), STRING_LIST);
  }

  WebhookSummary toSummary(Webhook webhook) {
    return new WebhookSummary(
        webhook.getId(),
        webhook.getUrl(),
        webhook.getDescription(),
        parseEventTypes(webhook),
        webhook.isEnabled(),
        webhook.getConsecutiveFailures(),
        webhook.getCircuitOpenUntil(),
        webhook.getCreatedAt(),
        webhook.getUpdatedAt());
  }

  private static List<String> normalizeEventTypes(List<String> raw) {
    if (raw == null || raw.isEmpty()) {
      throw new IllegalArgumentException("Webhook must subscribe to at least one event type.");
    }
    TreeSet<String> normalized = new TreeSet<>();
    for (String entry : raw) {
      if (entry == null || entry.isBlank()) {
        throw new IllegalArgumentException("Webhook event type must not be blank.");
      }
      String trimmed = entry.strip();
      if (!CloudEventTypes.isSupportedSubscription(trimmed)) {
        throw new IllegalArgumentException("Unsupported webhook event type '" + trimmed + "'.");
      }
      normalized.add(trimmed);
    }
    return List.copyOf(normalized);
  }
}
