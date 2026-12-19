package io.github.olly_org.olly.room.web;

import io.github.olly_org.olly.room.RoomSummary;
import java.time.Instant;
import java.util.UUID;

record RoomSummaryResponse(
    UUID roomId,
    UUID sessionId,
    String kind,
    long version,
    int participantCount,
    Instant nextDeadline) {

  static RoomSummaryResponse from(RoomSummary summary) {
    return new RoomSummaryResponse(
        summary.roomId(),
        summary.sessionId(),
        summary.kind().id(),
        summary.version(),
        summary.participantCount(),
        summary.nextDeadline());
  }
}
