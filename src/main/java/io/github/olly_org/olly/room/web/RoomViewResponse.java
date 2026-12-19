package io.github.olly_org.olly.room.web;

import io.github.olly_org.olly.room.RoomViewSnapshot;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record RoomViewResponse(UUID roomId, long version, Instant nextDeadline, JsonNode view) {
  static RoomViewResponse from(RoomViewSnapshot snapshot) {
    return new RoomViewResponse(
        snapshot.roomId(), snapshot.version(), snapshot.nextDeadline(), snapshot.view());
  }
}
