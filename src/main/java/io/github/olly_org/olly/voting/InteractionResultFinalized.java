package io.github.olly_org.olly.voting;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Published once a closed interaction's final counts, winners and scores have been persisted. */
public record InteractionResultFinalized(
    UUID interactionId,
    UUID sessionId,
    UUID tenantId,
    Map<String, Long> counts,
    List<String> winners,
    Map<UUID, Long> pointsAwarded,
    Instant finalizedAt) {
  public InteractionResultFinalized {
    counts = Map.copyOf(counts);
    winners = List.copyOf(winners);
    pointsAwarded = Map.copyOf(pointsAwarded);
  }
}
