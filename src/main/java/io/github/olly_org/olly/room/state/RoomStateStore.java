package io.github.olly_org.olly.room.state;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Stores the latest snapshot of each active room for failover and view reconstruction. Timers are
 * stored as absolute {@link RoomSnapshot#nextDeadline() deadlines} so a new owner resumes them at
 * the exact same instant.
 */
public interface RoomStateStore {
  /**
   * Stores the snapshot if its version is strictly greater than any stored snapshot for the room.
   *
   * @return {@code true} if the snapshot was saved, {@code false} if ignored as stale
   */
  boolean save(RoomSnapshot snapshot);

  /** Returns the latest snapshot for the room, if present. */
  Optional<RoomSnapshot> find(UUID roomId);

  /** Returns the latest snapshot for a session's room, if present. */
  Optional<RoomSnapshot> findBySessionId(UUID sessionId);

  /** Returns room ids whose stored absolute deadline is at or before {@code now}. */
  List<UUID> findDueRooms(Instant now);

  /** Deletes any stored snapshot for the room. */
  void delete(UUID roomId);
}
