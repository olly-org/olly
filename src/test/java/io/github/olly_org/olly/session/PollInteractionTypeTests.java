package io.github.olly_org.olly.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PollInteractionTypeTests {
  private final JsonMapper json = JsonMapper.builder().build();
  private final PollInteractionType poll = new PollInteractionType();

  @Test
  void numbersOptionsAndTrimsText() {
    JsonNode stored =
        poll.validate(
            json.readTree(
                "{\"question\": \" Best colour? \", \"options\": [\" Red\", \"Blue \"]}"));

    assertThat(stored)
        .isEqualTo(
            json.readTree(
                """
                {"question": "Best colour?",
                 "options": [{"id": "1", "label": "Red"}, {"id": "2", "label": "Blue"}]}
                """));
  }

  @Test
  void offersTheStoredOptionIdsAsChoices() {
    JsonNode stored =
        poll.validate(json.readTree("{\"question\": \"q\", \"options\": [\"a\", \"b\", \"c\"]}"));

    assertThat(poll.choices(stored)).containsExactlyInAnyOrder("1", "2", "3");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "[]",
        "\"poll\"",
        "{\"options\": [\"a\", \"b\"]}",
        "{\"question\": \"  \", \"options\": [\"a\", \"b\"]}",
        "{\"question\": 7, \"options\": [\"a\", \"b\"]}",
        "{\"question\": \"q\"}",
        "{\"question\": \"q\", \"options\": \"a, b\"}",
        "{\"question\": \"q\", \"options\": [\"a\"]}",
        "{\"question\": \"q\", \"options\": [\"a\", \"\"]}",
        "{\"question\": \"q\", \"options\": [\"a\", {\"label\": \"b\"}]}",
        "{\"question\": \"q\", \"options\": [\"Red\", \"red \"]}",
        "{\"question\": \"q\", \"options\": [\"a\", \"b\"], \"multiple\": true}"
      })
  void rejectsInvalidDefinitions(String definition) {
    assertThatThrownBy(() -> poll.validate(json.readTree(definition)))
        .isInstanceOf(InvalidInteractionDefinitionException.class);
  }

  @Test
  void enforcesLengthAndOptionLimits() {
    String longQuestion = "q".repeat(PollInteractionType.MAX_QUESTION_LENGTH + 1);
    String tooManyOptions =
        IntStream.rangeClosed(1, PollInteractionType.MAX_OPTIONS + 1)
            .mapToObj(i -> "\"o" + i + "\"")
            .reduce((a, b) -> a + "," + b)
            .orElseThrow();

    assertThatThrownBy(() ->
            poll.validate(
                json.readTree(
                    "{\"question\": \"" + longQuestion + "\", \"options\": [\"a\", \"b\"]}")))
        .isInstanceOf(InvalidInteractionDefinitionException.class);
    assertThatThrownBy(() ->
            poll.validate(
                json.readTree("{\"question\": \"q\", \"options\": [" + tooManyOptions + "]}")))
        .isInstanceOf(InvalidInteractionDefinitionException.class);
  }
}
