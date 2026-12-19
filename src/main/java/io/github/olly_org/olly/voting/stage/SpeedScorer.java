package io.github.olly_org.olly.voting.stage;

import io.github.olly_org.olly.voting.ingest.Vote;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Awards base points plus a linear speed bonus for correct answers, using the server's receive time
 * between when the interaction opened and when it closed.
 */
final class SpeedScorer implements Scorer {
  static final long BASE_POINTS = 500;
  static final long MAX_SPEED_BONUS = 500;

  @Override
  public Map<UUID, Long> score(Map<UUID, Vote> votes, Outcome outcome) {
    return score(votes, outcome, ResolutionContext.EMPTY);
  }

  @Override
  public Map<UUID, Long> score(Map<UUID, Vote> votes, Outcome outcome, ResolutionContext context) {
    if (outcome.winners().isEmpty() || votes.isEmpty()) {
      return Map.of();
    }
    Set<String> correct = new HashSet<>(outcome.winners());
    Map<UUID, Long> awarded = new HashMap<>();
    for (Map.Entry<UUID, Vote> entry : votes.entrySet()) {
      Vote vote = entry.getValue();
      if (correct.contains(vote.choice())) {
        awarded.put(entry.getKey(), BASE_POINTS + speedBonus(vote.receivedAt(), context));
      }
    }
    return Map.copyOf(awarded);
  }

  private static long speedBonus(Instant receivedAt, ResolutionContext context) {
    Instant openedAt = context.openedAt();
    Instant closedAt = context.closedAt();
    if (openedAt == null || closedAt == null || !closedAt.isAfter(openedAt)) {
      return MAX_SPEED_BONUS;
    }
    long windowNanos = Duration.between(openedAt, closedAt).toNanos();
    long elapsedNanos = Duration.between(openedAt, receivedAt).toNanos();
    long clamped = Math.clamp(elapsedNanos, 0L, windowNanos);
    double ratio = 1.0 - ((double) clamped / windowNanos);
    return Math.clamp(Math.round(MAX_SPEED_BONUS * ratio), 0L, MAX_SPEED_BONUS);
  }
}
