package io.github.olly_org.olly.voting.leaderboard;

import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.session.SessionNotFoundException;
import io.github.olly_org.olly.session.SessionService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Accumulates participant scores per session and returns ranked leaderboards. */
@Service
public class LeaderboardService {
  public static final int DEFAULT_LIMIT = 50;
  public static final int MAX_LIMIT = 100;

  private final StoredLeaderboardEntryRepository entries;
  private final SessionService sessions;
  private final TenantContext tenants;

  LeaderboardService(
      StoredLeaderboardEntryRepository entries, SessionService sessions, TenantContext tenants) {
    this.entries = entries;
    this.sessions = sessions;
    this.tenants = tenants;
  }

  /** Adds non-negative points for participants in a session. Zero-point entries are ignored. */
  @Transactional
  public void award(UUID sessionId, UUID tenantId, Map<UUID, Long> pointsByParticipant) {
    if (pointsByParticipant == null || pointsByParticipant.isEmpty()) {
      return;
    }
    Map<UUID, Long> ordered = new TreeMap<>(pointsByParticipant);
    for (Map.Entry<UUID, Long> award : ordered.entrySet()) {
      long points = award.getValue();
      if (points < 0) {
        throw new IllegalArgumentException("Points must not be negative.");
      }
      if (points == 0) {
        continue;
      }
      UUID participantId = award.getKey();
      StoredLeaderboardEntry entry =
          entries
              .findByTenantIdAndSessionIdAndParticipantId(tenantId, sessionId, participantId)
              .map(existing -> {
                existing.add(points);
                return existing;
              })
              .orElseGet(() ->
                  StoredLeaderboardEntry.create(
                      Ids.newId(), tenantId, sessionId, participantId, points));
      entries.save(entry);
    }
  }

  /**
   * Returns up to {@value #DEFAULT_LIMIT} top participants for the session in the current tenant.
   */
  public List<LeaderboardEntry> top(UUID sessionId) {
    return top(sessionId, DEFAULT_LIMIT);
  }

  /**
   * Returns up to {@code limit} top participants for the session, using standard competition
   * ranking (tied scores share a rank and leave a gap).
   */
  public List<LeaderboardEntry> top(UUID sessionId, int limit) {
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new IllegalArgumentException("Limit must be between 1 and " + MAX_LIMIT + ".");
    }
    sessions.find(sessionId).orElseThrow(() -> new SessionNotFoundException(sessionId));
    return topForTenant(tenants.currentTenantId(), sessionId, limit);
  }

  /** Returns the ranked top participants for a known tenant and session. */
  public List<LeaderboardEntry> topForTenant(UUID tenantId, UUID sessionId, int limit) {
    if (limit < 1 || limit > MAX_LIMIT) {
      throw new IllegalArgumentException("Limit must be between 1 and " + MAX_LIMIT + ".");
    }
    List<StoredLeaderboardEntry> stored =
        entries.findByTenantIdAndSessionIdOrderByScoreDescParticipantIdAsc(tenantId, sessionId);
    List<LeaderboardEntry> ranked = new ArrayList<>(Math.min(limit, stored.size()));
    int rank = 0;
    long previousScore = -1;
    for (int i = 0; i < stored.size() && i < limit; i++) {
      StoredLeaderboardEntry current = stored.get(i);
      if (i == 0 || current.getScore() != previousScore) {
        rank = i + 1;
        previousScore = current.getScore();
      }
      ranked.add(new LeaderboardEntry(current.getParticipantId(), current.getScore(), rank));
    }
    return List.copyOf(ranked);
  }
}
