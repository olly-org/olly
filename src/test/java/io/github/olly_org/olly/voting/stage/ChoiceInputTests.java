package io.github.olly_org.olly.voting.stage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.voting.ingest.InvalidVoteException;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ChoiceInputTests {
  private final ChoiceInput input = new ChoiceInput();

  @Test
  void acceptsAnOfferedChoiceAsGiven() {
    assertThat(input.accept("2", Set.of("1", "2"))).isEqualTo("2");
  }

  @Test
  void rejectsAnythingElse() {
    assertThatThrownBy(() -> input.accept("3", Set.of("1", "2")))
        .isInstanceOf(InvalidVoteException.class)
        .hasMessageContaining("Choice '3'");
    assertThatThrownBy(() -> input.accept(" 2", Set.of("1", "2")))
        .isInstanceOf(InvalidVoteException.class);
  }
}
