package io.github.olly_org.olly.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InteractionTests {
  private static final Instant OPENED = Instant.parse("2026-12-08T12:00:00Z");
  private static final Instant CLOSED = Instant.parse("2026-12-08T12:05:00Z");

  private static Interaction draft() {
    return Interaction.draft(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), InteractionKind.POLL, "{}");
  }

  @Test
  void startsAsADraft() {
    Interaction interaction = draft();

    assertThat(interaction.getState()).isEqualTo(Interaction.State.DRAFT);
    assertThat(interaction.getOpenedAt()).isNull();
    assertThat(interaction.getClosedAt()).isNull();
  }

  @Test
  void opensThenClosesRecordingTheTimes() {
    Interaction interaction = draft();

    interaction.open(OPENED);
    interaction.close(CLOSED);

    assertThat(interaction.getState()).isEqualTo(Interaction.State.CLOSED);
    assertThat(interaction.getOpenedAt()).isEqualTo(OPENED);
    assertThat(interaction.getClosedAt()).isEqualTo(CLOSED);
  }

  @Test
  void cannotCloseADraft() {
    Interaction interaction = draft();

    assertThatThrownBy(() -> interaction.close(CLOSED))
        .isInstanceOf(InteractionStateException.class)
        .hasMessageContaining("is DRAFT and can't become CLOSED");
  }

  @Test
  void cannotOpenTwiceOrReopen() {
    Interaction interaction = draft();
    interaction.open(OPENED);

    assertThatThrownBy(() -> interaction.open(OPENED))
        .isInstanceOf(InteractionStateException.class);
    interaction.close(CLOSED);
    assertThatThrownBy(() -> interaction.open(OPENED))
        .isInstanceOf(InteractionStateException.class);
  }
}
