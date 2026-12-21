package io.github.olly_org.olly.integration;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.room.RoomRoundRevealed;
import io.github.olly_org.olly.session.InteractionClosed;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.session.SessionClosed;
import io.github.olly_org.olly.session.SessionCreated;
import io.github.olly_org.olly.voting.InteractionResultFinalized;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Listens for committed domain events across Olly modules and enqueues {@code PENDING} webhook
 * deliveries for matching enabled tenant subscriptions.
 */
@ConditionalOnRole(Role.CORE)
@Component
class WebhookEventListener {
  private final CloudEventMapper mapper;
  private final WebhookRepository webhooks;
  private final WebhookDeliveryRepository deliveries;
  private final WebhookService webhookService;
  private final JsonMapper json;
  private final Clock clock;

  WebhookEventListener(
      CloudEventMapper mapper,
      WebhookRepository webhooks,
      WebhookDeliveryRepository deliveries,
      WebhookService webhookService,
      JsonMapper json,
      Clock clock) {
    this.mapper = mapper;
    this.webhooks = webhooks;
    this.deliveries = deliveries;
    this.webhookService = webhookService;
    this.json = json;
    this.clock = clock;
  }

  @ApplicationModuleListener
  void on(SessionCreated event) {
    enqueue(mapper.from(event));
  }

  @ApplicationModuleListener
  void on(SessionClosed event) {
    enqueue(mapper.from(event));
  }

  @ApplicationModuleListener
  void on(InteractionOpened event) {
    enqueue(mapper.from(event));
  }

  @ApplicationModuleListener
  void on(InteractionClosed event) {
    enqueue(mapper.from(event));
  }

  @ApplicationModuleListener
  void on(InteractionResultFinalized event) {
    enqueue(mapper.from(event));
  }

  @ApplicationModuleListener
  void on(RoomRoundRevealed event) {
    enqueue(mapper.from(event));
  }

  private void enqueue(MappedCloudEvent mapped) {
    List<Webhook> enabled =
        webhooks.findByTenantIdAndEnabledTrueOrderByCreatedAtAscIdAsc(mapped.tenantId());
    if (enabled.isEmpty()) {
      return;
    }
    CloudEvent cloudEvent = mapped.event();
    String payload = null;
    Instant now = clock.instant();
    for (Webhook webhook : enabled) {
      List<String> subscribed = webhookService.parseEventTypes(webhook);
      if (!subscribed.contains(CloudEventTypes.WILDCARD)
          && !subscribed.contains(cloudEvent.type())) {
        continue;
      }
      if (payload == null) {
        payload = json.writeValueAsString(cloudEvent);
      }
      deliveries.save(
          WebhookDelivery.pending(
              Ids.newId(),
              mapped.tenantId(),
              webhook.getId(),
              cloudEvent.id(),
              cloudEvent.type(),
              payload,
              now));
    }
  }
}
