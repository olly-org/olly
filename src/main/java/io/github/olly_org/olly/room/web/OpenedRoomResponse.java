package io.github.olly_org.olly.room.web;

import io.github.olly_org.olly.room.OpenedRoom;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record OpenedRoomResponse(
    UUID roomId,
    UUID sessionId,
    String joinCode,
    String kind,
    String hostToken,
    long version,
    Instant nextDeadline,
    JsonNode view) {

  static OpenedRoomResponse from(OpenedRoom opened) {
    return new OpenedRoomResponse(
        opened.roomId(),
        opened.sessionId(),
        opened.joinCode(),
        opened.kind().id(),
        opened.hostToken(),
        opened.version(),
        opened.nextDeadline(),
        opened.view());
  }
}
