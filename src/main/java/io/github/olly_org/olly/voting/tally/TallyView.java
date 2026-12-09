package io.github.olly_org.olly.voting.tally;

import java.util.Optional;
import java.util.UUID;

/** Latest tally snapshot per interaction. */
public interface TallyView {
  /** Stores the snapshot unless a newer one (higher seq) is already stored for its interaction. */
  void put(TallySnapshot snapshot);

  /** Returns the newest stored snapshot for the interaction, or empty if none has been stored. */
  Optional<TallySnapshot> latest(UUID interactionId);
}
