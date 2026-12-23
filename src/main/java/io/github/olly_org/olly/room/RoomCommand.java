package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Serialized command routed through {@code RoomRouter} to a room's authoritative owner. */
record RoomCommand(
    Type type,
    UUID commandId,
    UUID sessionId,
    UUID tenantId,
    String sessionKind,
    String hostTokenHash,
    UUID participantId,
    String displayName,
    String tokenHash,
    UUID inputId,
    String inputKind,
    JsonNode payload,
    Instant timestamp,
    String replyTo) {

  enum Type {
    OPEN,
    JOIN,
    INPUT,
    TICK
  }

  RoomCommand withReplyTo(String replyTo) {
    return new RoomCommand(
        type,
        commandId,
        sessionId,
        tenantId,
        sessionKind,
        hostTokenHash,
        participantId,
        displayName,
        tokenHash,
        inputId,
        inputKind,
        payload,
        timestamp,
        replyTo);
  }

  static RoomCommand open(
      UUID commandId,
      UUID sessionId,
      UUID tenantId,
      String sessionKind,
      String hostTokenHash,
      Instant now) {
    return new RoomCommand(
        Type.OPEN,
        commandId,
        sessionId,
        tenantId,
        sessionKind,
        hostTokenHash,
        null,
        null,
        null,
        null,
        null,
        null,
        now,
        null);
  }

  static RoomCommand join(
      UUID commandId,
      UUID tenantId,
      UUID participantId,
      String displayName,
      String resumeTokenHash,
      Instant now) {
    return new RoomCommand(
        Type.JOIN,
        commandId,
        null,
        tenantId,
        null,
        null,
        participantId,
        displayName,
        resumeTokenHash,
        null,
        null,
        null,
        now,
        null);
  }

  static RoomCommand input(
      UUID commandId,
      UUID tenantId,
      UUID inputId,
      String tokenHash,
      String inputKind,
      JsonNode payload,
      Instant receivedAt) {
    return new RoomCommand(
        Type.INPUT,
        commandId,
        null,
        tenantId,
        null,
        null,
        null,
        null,
        tokenHash,
        inputId,
        inputKind,
        payload,
        receivedAt,
        null);
  }

  static RoomCommand tick(UUID commandId, Instant now) {
    return new RoomCommand(
        Type.TICK, commandId, null, null, null, null, null, null, null, null, null, null, now,
        null);
  }
}
