package io.github.olly_org.olly.identity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.ListCrudRepository;

interface ApiKeyRepository extends ListCrudRepository<ApiKey, UUID> {
  Optional<ApiKey> findByTenantIdAndId(UUID tenantId, UUID id);

  List<ApiKey> findByTenantIdOrderByCreatedAtAscIdAsc(UUID tenantId);

  Optional<ApiKey> findByKeyHash(String keyHash);
}
