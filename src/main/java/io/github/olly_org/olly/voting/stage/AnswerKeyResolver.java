package io.github.olly_org.olly.voting.stage;

import java.util.List;
import java.util.Map;

/** Resolves an interaction against its hidden answer key rather than vote counts. */
final class AnswerKeyResolver implements Resolver {
  @Override
  public Outcome resolve(Map<String, Long> counts) {
    return new Outcome(List.of());
  }

  @Override
  public Outcome resolve(Map<String, Long> counts, ResolutionContext context) {
    return context
        .answer()
        .map(answer -> new Outcome(List.of(answer)))
        .orElse(new Outcome(List.of()));
  }
}
