package io.github.olly_org.olly.voting.result;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Version;
import org.springframework.data.relational.core.mapping.Table;

/** A closed interaction's final result. It never changes once saved. */
@Table("interaction_results")
class StoredResult {
  @Id private final UUID interactionId;
  private final UUID tenantId;

  /** JSON object of votes per counted value. */
  private final String counts;

  /** JSON array of the winning values. */
  private final String winners;

  @Version private Integer version;
  @CreatedDate private Instant createdAt;

  @PersistenceCreator
  StoredResult(
      UUID interactionId,
      UUID tenantId,
      String counts,
      String winners,
      Integer version,
      Instant createdAt) {
    this.interactionId = interactionId;
    this.tenantId = tenantId;
    this.counts = counts;
    this.winners = winners;
    this.version = version;
    this.createdAt = createdAt;
  }

  static StoredResult of(UUID interactionId, UUID tenantId, String counts, String winners) {
    return new StoredResult(interactionId, tenantId, counts, winners, null, null);
  }

  UUID getInteractionId() {
    return interactionId;
  }

  String getCounts() {
    return counts;
  }

  String getWinners() {
    return winners;
  }

  Instant getCreatedAt() {
    return createdAt;
  }
}
