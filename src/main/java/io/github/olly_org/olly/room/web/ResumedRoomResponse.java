package io.github.olly_org.olly.room.web;

import io.github.olly_org.olly.room.ResumedRoom;
import io.github.olly_org.olly.room.Viewer;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record ResumedRoomResponse(
    UUID roomId,
    UUID sessionId,
    String role,
    UUID participantId,
    String displayName,
    long version,
    Instant nextDeadline,
    JsonNode view) {

  static ResumedRoomResponse from(ResumedRoom resumed) {
    String role = resumed.viewer() instanceof Viewer.Host ? "HOST" : "PLAYER";
    return new ResumedRoomResponse(
        resumed.roomId(),
        resumed.sessionId(),
        role,
        resumed.participantId(),
        resumed.displayName(),
        resumed.version(),
        resumed.nextDeadline(),
        resumed.view());
  }
}
