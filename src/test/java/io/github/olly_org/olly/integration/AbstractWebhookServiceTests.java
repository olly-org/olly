package io.github.olly_org.olly.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.identity.Tenant;
import io.github.olly_org.olly.identity.TenantScope;
import io.github.olly_org.olly.identity.TenantService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
abstract class AbstractWebhookServiceTests {
  private static final String PUBLIC_URL = "https://93.184.216.34/hooks/olly";
  private static final String PUBLIC_URL_2 = "https://93.184.216.34/hooks/olly-v2";

  @Autowired WebhookService webhooks;
  @Autowired TenantService tenants;

  @Test
  void createsListsUpdatesDeletesAndIsolatesWebhooksAcrossTenants() {
    Tenant tenantA = tenants.create("wh-a-" + shortId(), "Webhook Tenant A");
    Tenant tenantB = tenants.create("wh-b-" + shortId(), "Webhook Tenant B");

    UUID webhookAId;
    try (var _ = TenantScope.bind(tenantA.getId())) {
      CreatedWebhook created =
          webhooks.create(
              PUBLIC_URL,
              "Primary sink",
              List.of(
                  CloudEventTypes.SESSION_CLOSED,
                  CloudEventTypes.SESSION_CREATED,
                  CloudEventTypes.SESSION_CREATED));
      assertThat(created.signingSecret()).startsWith(WebhookSigner.SECRET_PREFIX);
      assertThat(created.webhook().id().version()).isEqualTo(7);
      assertThat(created.webhook().eventTypes())
          .containsExactly(CloudEventTypes.SESSION_CLOSED, CloudEventTypes.SESSION_CREATED);
      assertThat(created.webhook().enabled()).isTrue();
      webhookAId = created.webhook().id();

      WebhookSummary updated =
          webhooks.update(
              webhookAId, PUBLIC_URL_2, "Updated sink", List.of(CloudEventTypes.WILDCARD), false);
      assertThat(updated.url()).isEqualTo(PUBLIC_URL_2);
      assertThat(updated.description()).isEqualTo("Updated sink");
      assertThat(updated.eventTypes()).containsExactly("*");
      assertThat(updated.enabled()).isFalse();

      // Tenant B cannot view, list, update or delete Tenant A's webhook.
      try (var _ = TenantScope.bind(tenantB.getId())) {
        assertThat(webhooks.find(webhookAId)).isEmpty();
        assertThat(webhooks.list()).isEmpty();
        assertThatThrownBy(() -> webhooks.update(webhookAId, null, "hacked", null, true))
            .isInstanceOf(WebhookNotFoundException.class);
        assertThatThrownBy(() -> webhooks.delete(webhookAId))
            .isInstanceOf(WebhookNotFoundException.class);
      }

      webhooks.delete(webhookAId);
      assertThat(webhooks.find(webhookAId)).isEmpty();
    }
  }

  @Test
  void rejectsPrivateUrlsNonHttpsAndUnsupportedEventTypes() {
    assertThatThrownBy(() ->
            webhooks.create(
                "https://127.0.0.1/hook", "loopback", List.of(CloudEventTypes.WILDCARD)))
        .isInstanceOf(InvalidWebhookUrlException.class);
    assertThatThrownBy(() ->
            webhooks.create(
                "https://169.254.169.254/latest/meta-data",
                "metadata",
                List.of(CloudEventTypes.WILDCARD)))
        .isInstanceOf(InvalidWebhookUrlException.class);
    assertThatThrownBy(() ->
            webhooks.create(
                "http://93.184.216.34/hook", "plain http", List.of(CloudEventTypes.WILDCARD)))
        .isInstanceOf(InvalidWebhookUrlException.class);
    assertThatThrownBy(
            () -> webhooks.create(PUBLIC_URL, "bad event", List.of("io.github.olly.unknown.v1")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static String shortId() {
    return UUID.randomUUID().toString().substring(0, 8);
  }
}
