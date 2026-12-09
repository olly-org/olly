package io.github.olly_org.olly.voting.stage;

import io.github.olly_org.olly.voting.ingest.Vote;
import java.util.Map;
import java.util.UUID;

/** For kinds that award no points, such as polls. */
final class NoScorer implements Scorer {
  @Override
  public Map<UUID, Long> score(Map<UUID, Vote> votes, Outcome outcome) {
    return Map.of();
  }
}
