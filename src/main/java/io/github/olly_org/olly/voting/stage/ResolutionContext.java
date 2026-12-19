package io.github.olly_org.olly.voting.stage;

import java.time.Instant;
import java.util.Optional;

/** Context known when an interaction closes, used by resolvers and scorers that need it. */
public record ResolutionContext(Instant openedAt, Instant closedAt, String correctChoice) {
  public static final ResolutionContext EMPTY = new ResolutionContext(null, null, null);

  public Optional<String> answer() {
    return Optional.ofNullable(correctChoice);
  }
}
