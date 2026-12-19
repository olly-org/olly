package io.github.olly_org.olly.session;

import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * A quiz question: a question, 2 to 20 options and a {@code correctOption} id. The correct option
 * is hidden from clients until the interaction closes.
 */
@Component
class QuizInteractionType implements InteractionType {
  static final int MIN_OPTIONS = 2;
  static final int MAX_OPTIONS = 20;
  static final int MAX_QUESTION_LENGTH = 500;
  static final int MAX_OPTION_LENGTH = 200;

  @Override
  public InteractionKind kind() {
    return InteractionKind.QUIZ;
  }

  @Override
  public String displayName() {
    return "Quiz";
  }

  @Override
  public JsonNode validate(JsonNode definition) {
    if (definition == null || !definition.isObject()) {
      throw invalid(
          "A quiz definition must be an object with a question, options and correctOption.");
    }
    for (String name : definition.propertyNames()) {
      if (!name.equals("question") && !name.equals("options") && !name.equals("correctOption")) {
        throw invalid("Unknown quiz field '" + name + "'.");
      }
    }
    String question = text(definition.get("question"), "question", MAX_QUESTION_LENGTH);

    JsonNode options = definition.get("options");
    if (options == null || !options.isArray()) {
      throw invalid("A quiz needs an options array.");
    }
    if (options.size() < MIN_OPTIONS || options.size() > MAX_OPTIONS) {
      throw invalid("A quiz needs between " + MIN_OPTIONS + " and " + MAX_OPTIONS + " options.");
    }

    ObjectNode stored = JsonNodeFactory.instance.objectNode();
    stored.put("question", question);
    ArrayNode storedOptions = stored.putArray("options");
    Set<String> seen = new HashSet<>();
    Set<String> optionIds = new HashSet<>();
    for (int i = 0; i < options.size(); i++) {
      String label = text(options.get(i), "option", MAX_OPTION_LENGTH);
      if (!seen.add(label.toLowerCase(Locale.ROOT))) {
        throw invalid("Option '" + label + "' appears more than once.");
      }
      String id = String.valueOf(i + 1);
      optionIds.add(id);
      storedOptions.addObject().put("id", id).put("label", label);
    }

    JsonNode correctNode = definition.get("correctOption");
    if (correctNode == null || !correctNode.isString() || correctNode.stringValue().isBlank()) {
      throw invalid("A quiz needs a non-blank correctOption id.");
    }
    String correctOption = correctNode.stringValue().strip();
    if (!optionIds.contains(correctOption)) {
      throw invalid("correctOption '" + correctOption + "' must match one of the option ids.");
    }
    stored.put("correctOption", correctOption);
    return stored;
  }

  @Override
  public Set<String> choices(JsonNode definition) {
    return definition
        .get("options")
        .valueStream()
        .map(option -> option.get("id").stringValue())
        .collect(Collectors.toUnmodifiableSet());
  }

  @Override
  public JsonNode publicDefinition(JsonNode definition, Interaction.State state) {
    if (state == Interaction.State.CLOSED || !(definition instanceof ObjectNode object)) {
      return definition;
    }
    ObjectNode redacted = object.deepCopy();
    redacted.remove("correctOption");
    return redacted;
  }

  @Override
  public Optional<String> correctChoice(JsonNode definition) {
    JsonNode node = definition.get("correctOption");
    return node != null && node.isString() ? Optional.of(node.stringValue()) : Optional.empty();
  }

  private static String text(JsonNode node, String field, int maxLength) {
    if (node == null || !node.isString() || node.stringValue().isBlank()) {
      throw invalid("Each quiz " + field + " must be non-blank text.");
    }
    String value = node.stringValue().strip();
    if (value.length() > maxLength) {
      throw invalid("A quiz " + field + " can be at most " + maxLength + " characters.");
    }
    return value;
  }

  private static InvalidInteractionDefinitionException invalid(String message) {
    return new InvalidInteractionDefinitionException(message);
  }
}
