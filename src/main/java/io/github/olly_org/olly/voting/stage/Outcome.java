package io.github.olly_org.olly.voting.stage;

import java.util.List;

/**
 * An interaction's result: the winning values, several on a tie and none if nobody voted.
 *
 * @param winners in ascending order
 */
public record Outcome(List<String> winners) {
  public Outcome {
    winners = List.copyOf(winners);
  }
}
