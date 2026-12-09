package io.github.olly_org.olly.session;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.ListCrudRepository;

interface InteractionRepository extends ListCrudRepository<Interaction, UUID> {
  Optional<Interaction> findByTenantIdAndId(UUID tenantId, UUID id);

  List<Interaction> findByTenantIdAndSessionIdInOrderByCreatedAtAscIdAsc(
      UUID tenantId, Collection<UUID> sessionIds);
}
