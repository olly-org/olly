package io.github.olly_org.olly.session;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * A question with fixed options. Clients send {@code {"question": "...", "options": ["...", ...]}};
 * the stored form numbers the options, {@code {"id": "1", "label": "..."}}, and votes name an
 * option by its id.
 */
@Component
class PollInteractionType implements InteractionType {
  static final int MAX_QUESTION_LENGTH = 300;
  static final int MIN_OPTIONS = 2;
  static final int MAX_OPTIONS = 20;
  static final int MAX_OPTION_LENGTH = 100;

  @Override
  public InteractionKind kind() {
    return InteractionKind.POLL;
  }

  @Override
  public String displayName() {
    return "Poll";
  }

  @Override
  public JsonNode validate(JsonNode definition) {
    if (definition == null || !definition.isObject()) {
      throw invalid("A poll definition must be an object with a question and options.");
    }
    for (String name : definition.propertyNames()) {
      if (!name.equals("question") && !name.equals("options")) {
        throw invalid("Unknown poll field '" + name + "'.");
      }
    }
    String question = text(definition.get("question"), "question", MAX_QUESTION_LENGTH);

    JsonNode options = definition.get("options");
    if (options == null || !options.isArray()) {
      throw invalid("A poll needs an options array.");
    }
    if (options.size() < MIN_OPTIONS || options.size() > MAX_OPTIONS) {
      throw invalid("A poll needs between " + MIN_OPTIONS + " and " + MAX_OPTIONS + " options.");
    }

    ObjectNode stored = JsonNodeFactory.instance.objectNode();
    stored.put("question", question);
    ArrayNode storedOptions = stored.putArray("options");
    Set<String> seen = new HashSet<>();
    for (int i = 0; i < options.size(); i++) {
      String label = text(options.get(i), "option", MAX_OPTION_LENGTH);
      if (!seen.add(label.toLowerCase(Locale.ROOT))) {
        throw invalid("Option '" + label + "' appears more than once.");
      }
      storedOptions.addObject().put("id", String.valueOf(i + 1)).put("label", label);
    }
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

  private static String text(JsonNode node, String field, int maxLength) {
    if (node == null || !node.isString() || node.stringValue().isBlank()) {
      throw invalid("Each poll " + field + " must be non-blank text.");
    }
    String value = node.stringValue().strip();
    if (value.length() > maxLength) {
      throw invalid("A poll " + field + " can be at most " + maxLength + " characters.");
    }
    return value;
  }

  private static InvalidInteractionDefinitionException invalid(String message) {
    return new InvalidInteractionDefinitionException(message);
  }
}
