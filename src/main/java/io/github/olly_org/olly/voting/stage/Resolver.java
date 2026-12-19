package io.github.olly_org.olly.voting.stage;

import java.util.Map;

/** Decides an interaction's outcome from its final counts. */
public interface Resolver {
  Outcome resolve(Map<String, Long> counts);

  default Outcome resolve(Map<String, Long> counts, ResolutionContext context) {
    return resolve(counts);
  }
}
