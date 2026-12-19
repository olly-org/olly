package io.github.olly_org.olly.voting.leaderboard;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.repository.ListCrudRepository;

interface StoredLeaderboardEntryRepository
    extends ListCrudRepository<StoredLeaderboardEntry, UUID> {
  Optional<StoredLeaderboardEntry> findByTenantIdAndSessionIdAndParticipantId(
      UUID tenantId, UUID sessionId, UUID participantId);

  List<StoredLeaderboardEntry> findByTenantIdAndSessionIdOrderByScoreDescParticipantIdAsc(
      UUID tenantId, UUID sessionId);
}
