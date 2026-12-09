package io.github.olly_org.olly.voting.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.voting.ingest.Vote;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RecipesTests {
  private final Recipes recipes = TestRecipes.builtIn();

  @Test
  void findsRecipesByKind() {
    assertThat(recipes.find(InteractionKind.POLL)).isPresent();
    assertThat(recipes.find(new InteractionKind("acme.bingo"))).isEmpty();
  }

  @Test
  void rejectsTwoRecipesForOneKind() {
    Recipe poll = new RecipeConfiguration().pollRecipe();

    assertThatThrownBy(() -> new Recipes(List.of(poll, poll)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("'poll'");
  }

  @Test
  void pollCountsChoicesAndPicksThePluralityWithoutPoints() {
    Recipe poll = recipes.find(InteractionKind.POLL).orElseThrow();
    Aggregate aggregate = poll.aggregator().start();
    Set<String> choices = Set.of("1", "2");

    aggregate.apply(vote(poll.input().accept("1", choices)));
    aggregate.apply(vote(poll.input().accept("2", choices)));
    aggregate.apply(vote(poll.input().accept("2", choices)));
    Outcome outcome = poll.resolver().resolve(aggregate.counts());

    assertThat(outcome.winners()).containsExactly("2");
    assertThat(poll.scorer().score(aggregate.votes(), outcome)).isEmpty();
  }

  private static Vote vote(String choice) {
    return new Vote(
        UUID.randomUUID(),
        UUID.randomUUID(),
        InteractionKind.POLL,
        UUID.randomUUID(),
        choice,
        Instant.now());
  }
}
