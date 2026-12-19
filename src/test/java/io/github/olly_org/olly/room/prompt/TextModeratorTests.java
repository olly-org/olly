package io.github.olly_org.olly.room.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.room.RoomInputException;
import java.util.List;
import org.junit.jupiter.api.Test;

class TextModeratorTests {
  @Test
  void cleansWhitespaceAndControlCharacters() {
    TextModerator moderator = new TextModerator(List.of());

    assertThat(moderator.moderate("  Hello\u0007   world\t\nagain!  "))
        .isEqualTo("Hello world again!");
  }

  @Test
  void rejectsBlankOverlongAndBlockedSubmissionsWithoutEchoingBlockedText() {
    TextModerator moderator = new TextModerator(List.of("banword"));

    assertThatThrownBy(() -> moderator.moderate("   ")).isInstanceOf(RoomInputException.class);
    assertThatThrownBy(() -> moderator.moderate("a".repeat(TextModerator.MAX_LENGTH + 1)))
        .isInstanceOf(RoomInputException.class);

    assertThatThrownBy(() -> moderator.moderate("This is $h1t!"))
        .isInstanceOf(RoomInputException.class)
        .hasMessage("Submission was rejected by moderation.");
    assertThatThrownBy(() -> moderator.moderate("totally BANW0RD here"))
        .isInstanceOf(RoomInputException.class)
        .hasMessage("Submission was rejected by moderation.");
  }

  @Test
  void allowsNormalWordsThatContainNoBlockedTokens() {
    TextModerator moderator = new TextModerator(List.of());

    assertThat(moderator.moderate("Classic pineapple pizza")).isEqualTo("Classic pineapple pizza");
  }
}
