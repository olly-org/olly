package io.github.olly_org.olly.voting.stage;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

class PluralityResolverTests {
  private final PluralityResolver resolver = new PluralityResolver();

  @Test
  void picksTheValueWithTheMostVotes() {
    assertThat(resolver.resolve(Map.of("1", 3L, "2", 5L, "3", 0L)).winners()).containsExactly("2");
  }

  @Test
  void listsEveryTiedValueInOrder() {
    assertThat(resolver.resolve(Map.of("3", 4L, "1", 4L, "2", 1L)).winners())
        .containsExactly("1", "3");
  }

  @Test
  void hasNoWinnerWithoutVotes() {
    assertThat(resolver.resolve(Map.of("1", 0L, "2", 0L)).winners()).isEmpty();
    assertThat(resolver.resolve(Map.of()).winners()).isEmpty();
  }
}
