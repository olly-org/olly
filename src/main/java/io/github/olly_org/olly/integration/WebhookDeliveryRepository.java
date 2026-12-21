package io.github.olly_org.olly.integration;

import io.github.olly_org.olly.integration.WebhookDelivery.State;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.CrudRepository;

interface WebhookDeliveryRepository extends CrudRepository<WebhookDelivery, UUID> {
  List<WebhookDelivery> findTop50ByStateAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(
      State state, Instant now);

  List<WebhookDelivery> findTop100ByTenantIdAndWebhookIdOrderByCreatedAtDescIdDesc(
      UUID tenantId, UUID webhookId);
}
