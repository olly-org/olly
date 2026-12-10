package io.github.olly_org.olly.voting.stage;

import io.github.olly_org.olly.voting.ingest.Vote;
import java.util.Map;
import java.util.UUID;

/**
 * The running count of one interaction's votes. Votes arrive on many threads, each participant's in
 * the order they were cast, while counts are read on another.
 */
public interface Aggregate {
  /** Counts the vote and returns whether the counts changed. */
  boolean apply(Vote vote);

  /** Returns the votes per counted value. Values with no votes may be missing. */
  Map<String, Long> counts();

  /** Returns each participant's vote that currently counts. */
  Map<UUID, Vote> votes();
}
