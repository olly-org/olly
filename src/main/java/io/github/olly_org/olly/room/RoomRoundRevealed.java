package io.github.olly_org.olly.room;

import io.github.olly_org.olly.session.SessionKind;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Published when a room transition reveals round results and awards points to participants. */
public record RoomRoundRevealed(
    UUID roomId,
    UUID sessionId,
    UUID tenantId,
    SessionKind kind,
    long version,
    Map<UUID, Long> pointsAwarded,
    Instant revealedAt) {
  public RoomRoundRevealed {
    pointsAwarded = Map.copyOf(pointsAwarded);
  }
}
