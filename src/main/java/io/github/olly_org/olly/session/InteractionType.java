package io.github.olly_org.olly.session;

import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** One kind of interaction, such as a poll, and the rules for its definition. */
public interface InteractionType {
  InteractionKind kind();

  String displayName();

  /**
   * Checks a definition sent by a client and returns the form to store.
   *
   * @throws InvalidInteractionDefinitionException if the definition breaks this kind's rules
   */
  JsonNode validate(JsonNode definition);

  /** Returns the ids a participant may choose from, given a definition this kind stored. */
  Set<String> choices(JsonNode definition);

  /** Returns the definition safe to send to clients in the interaction's current state. */
  default JsonNode publicDefinition(JsonNode definition, Interaction.State state) {
    return definition;
  }

  /** Returns the correct choice id for kinds with an answer key, or empty if none. */
  default Optional<String> correctChoice(JsonNode definition) {
    return Optional.empty();
  }
}
