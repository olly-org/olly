package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * One host or participant action sent to a room.
 *
 * @param inputId client-generated UUID used for idempotency
 * @param actor who sent the input
 * @param kind game-defined action name, such as {@code submit} or {@code vote}
 * @param payload action-specific JSON data
 * @param receivedAt server-authoritative time the input was received
 */
public record RoomInput(
    UUID inputId, Viewer actor, String kind, JsonNode payload, Instant receivedAt) {
  public RoomInput {
    Objects.requireNonNull(inputId, "inputId");
    Objects.requireNonNull(actor, "actor");
    Objects.requireNonNull(receivedAt, "receivedAt");
    if (kind == null || kind.isBlank()) {
      throw new IllegalArgumentException("Input kind must not be blank.");
    }
    kind = kind.strip();
    payload = payload == null ? JsonNodeFactory.instance.objectNode() : payload;
  }
}
