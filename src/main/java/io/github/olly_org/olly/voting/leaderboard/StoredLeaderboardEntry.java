package io.github.olly_org.olly.voting.leaderboard;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Version;
import org.springframework.data.relational.core.mapping.Table;

@Table("leaderboard_entries")
class StoredLeaderboardEntry {
  @Id private final UUID id;
  private final UUID tenantId;
  private final UUID sessionId;
  private final UUID participantId;
  private long score;
  @Version private Integer version;
  @CreatedDate private Instant createdAt;
  @LastModifiedDate private Instant updatedAt;

  @PersistenceCreator
  StoredLeaderboardEntry(
      UUID id,
      UUID tenantId,
      UUID sessionId,
      UUID participantId,
      long score,
      Integer version,
      Instant createdAt,
      Instant updatedAt) {
    this.id = id;
    this.tenantId = tenantId;
    this.sessionId = sessionId;
    this.participantId = participantId;
    this.score = score;
    this.version = version;
    this.createdAt = createdAt;
    this.updatedAt = updatedAt;
  }

  static StoredLeaderboardEntry create(
      UUID id, UUID tenantId, UUID sessionId, UUID participantId, long initialScore) {
    return new StoredLeaderboardEntry(
        id, tenantId, sessionId, participantId, initialScore, null, null, null);
  }

  void add(long points) {
    if (points < 0) {
      throw new IllegalArgumentException("Points must not be negative.");
    }
    this.score = Math.addExact(this.score, points);
  }

  UUID getParticipantId() {
    return participantId;
  }

  long getScore() {
    return score;
  }
}
