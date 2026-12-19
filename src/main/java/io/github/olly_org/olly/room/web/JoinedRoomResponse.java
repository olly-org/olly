package io.github.olly_org.olly.room.web;

import io.github.olly_org.olly.room.JoinedRoom;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record JoinedRoomResponse(
    UUID roomId,
    UUID sessionId,
    UUID participantId,
    String displayName,
    String resumeToken,
    long version,
    Instant nextDeadline,
    JsonNode view) {

  static JoinedRoomResponse from(JoinedRoom joined) {
    return new JoinedRoomResponse(
        joined.roomId(),
        joined.sessionId(),
        joined.participantId(),
        joined.displayName(),
        joined.resumeToken(),
        joined.version(),
        joined.nextDeadline(),
        joined.view());
  }
}
