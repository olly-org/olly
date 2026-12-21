package io.github.olly_org.olly.integration;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.CrudRepository;

interface WebhookRepository extends CrudRepository<Webhook, UUID> {
  List<Webhook> findByTenantIdOrderByCreatedAtAscIdAsc(UUID tenantId);

  List<Webhook> findByTenantIdAndEnabledTrueOrderByCreatedAtAscIdAsc(UUID tenantId);

  Optional<Webhook> findByTenantIdAndId(UUID tenantId, UUID id);
}
