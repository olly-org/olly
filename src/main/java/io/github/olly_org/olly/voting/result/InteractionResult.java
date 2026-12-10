package io.github.olly_org.olly.voting.result;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A closed interaction's final result, counting only votes received by the time it closed.
 *
 * @param counts votes per counted value, including values nobody chose
 * @param winners the winning values in ascending order: several on a tie, none if nobody voted
 */
public record InteractionResult(
    UUID interactionId, Map<String, Long> counts, List<String> winners, Instant finalizedAt) {
  public InteractionResult {
    counts = Map.copyOf(counts);
    winners = List.copyOf(winners);
  }
}
