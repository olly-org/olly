package io.github.olly_org.olly.voting.result;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.ListCrudRepository;

interface StoredResultRepository extends ListCrudRepository<StoredResult, UUID> {
  Optional<StoredResult> findByTenantIdAndInteractionId(UUID tenantId, UUID interactionId);
}
