package io.github.olly_org.olly.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class QuizInteractionTypeTests {
  private final QuizInteractionType quiz = new QuizInteractionType();
  private final JsonMapper json = JsonMapper.builder().build();

  @Test
  void validatesStoresAndExtractsChoicesAndCorrectOption() {
    JsonNode stored =
        quiz.validate(
            json.readTree(
                """
                {"question": "  Capital of France? ",
                 "options": ["  Paris ", "Lyon", "Marseille"],
                 "correctOption": " 1 "}
                """));

    assertThat(stored.get("question").stringValue()).isEqualTo("Capital of France?");
    assertThat(quiz.choices(stored)).containsExactlyInAnyOrder("1", "2", "3");
    assertThat(quiz.correctChoice(stored)).contains("1");
  }

  @Test
  void hidesCorrectOptionUntilClosed() {
    JsonNode stored =
        quiz.validate(
            json.readTree(
                """
                {"question": "2 + 2?", "options": ["3", "4"], "correctOption": "2"}
                """));

    assertThat(quiz.publicDefinition(stored, Interaction.State.DRAFT).has("correctOption"))
        .isFalse();
    assertThat(quiz.publicDefinition(stored, Interaction.State.OPEN).has("correctOption"))
        .isFalse();
    assertThat(
            quiz.publicDefinition(stored, Interaction.State.CLOSED)
                .get("correctOption")
                .stringValue())
        .isEqualTo("2");
  }

  @Test
  void rejectsMissingInvalidOrUnknownFields() {
    assertThatThrownBy(() ->
            quiz.validate(json.readTree("{\"question\": \"2+2?\", \"options\": [\"3\", \"4\"]}")))
        .isInstanceOf(InvalidInteractionDefinitionException.class)
        .hasMessageContaining("correctOption");

    assertThatThrownBy(() ->
            quiz.validate(
                json.readTree(
                    "{\"question\": \"2+2?\", \"options\": [\"3\", \"4\"],"
                        + " \"correctOption\": \"3\"}")))
        .isInstanceOf(InvalidInteractionDefinitionException.class)
        .hasMessageContaining("correctOption");

    assertThatThrownBy(() ->
            quiz.validate(
                json.readTree(
                    "{\"question\": \"2+2?\", \"options\": [\"3\", \"4\"],"
                        + " \"correctOption\": \"1\", \"extra\": true}")))
        .isInstanceOf(InvalidInteractionDefinitionException.class)
        .hasMessageContaining("Unknown quiz field");
  }
}
