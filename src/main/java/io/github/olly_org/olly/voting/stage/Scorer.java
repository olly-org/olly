package io.github.olly_org.olly.voting.stage;

import io.github.olly_org.olly.voting.ingest.Vote;
import java.util.Map;
import java.util.UUID;

/** Awards points once an interaction's outcome is final, such as for a quiz's right answer. */
public interface Scorer {
  /**
   * Returns the points each participant earns; participants who earn none may be missing.
   *
   * @param votes each participant's vote that counted
   */
  Map<UUID, Long> score(Map<UUID, Vote> votes, Outcome outcome);

  default Map<UUID, Long> score(Map<UUID, Vote> votes, Outcome outcome, ResolutionContext context) {
    return score(votes, outcome);
  }
}
