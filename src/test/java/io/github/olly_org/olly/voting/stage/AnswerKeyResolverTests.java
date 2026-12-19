package io.github.olly_org.olly.voting.stage;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AnswerKeyResolverTests {
  private final AnswerKeyResolver resolver = new AnswerKeyResolver();

  @Test
  void resolvesToTheCorrectChoiceRegardlessOfVoteCounts() {
    Instant opened = Instant.parse("2026-12-10T12:00:00Z");
    ResolutionContext context = new ResolutionContext(opened, opened.plusSeconds(10), "2");

    Outcome outcome = resolver.resolve(Map.of("1", 100L, "2", 0L), context);

    assertThat(outcome.winners()).containsExactly("2");
  }

  @Test
  void returnsEmptyOutcomeWhenNoAnswerKeyIsProvided() {
    assertThat(resolver.resolve(Map.of("1", 5L), ResolutionContext.EMPTY).winners()).isEmpty();
  }
}
