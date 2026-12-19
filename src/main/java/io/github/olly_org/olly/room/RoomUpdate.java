package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.UUID;

/**
 * Lightweight notification published over pub/sub when a room transitions. Gateways read the
 * snapshot and project viewer-specific views so private player data never enters pub/sub.
 */
public record RoomUpdate(UUID roomId, long version, Instant updatedAt) {
  public static String channel(UUID roomId) {
    return "rooms/" + roomId;
  }
}
