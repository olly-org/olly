package io.github.olly_org.olly.voting.tally;

import java.util.Map;
import java.util.UUID;

/**
 * Full counts for one interaction at one moment. Clients keep the snapshot with the highest seq, so
 * a lost or reordered message is harmless.
 */
public record TallySnapshot(UUID interactionId, long seq, Map<String, Long> counts) {
  public TallySnapshot {
    counts = Map.copyOf(counts);
  }

  /** The pub/sub channel an interaction's snapshots are published on. */
  public static String channel(UUID interactionId) {
    return "interactions/" + interactionId + "/tally";
  }
}
