package io.github.olly_org.olly.room;

import io.github.olly_org.olly.session.SessionKind;
import java.time.Instant;
import java.util.UUID;

/** Public metadata for an active room, with no tokens or private game state. */
public record RoomSummary(
    UUID roomId,
    UUID sessionId,
    SessionKind kind,
    long version,
    int participantCount,
    Instant nextDeadline) {}
