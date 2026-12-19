package io.github.olly_org.olly.room.state;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory {@link RoomStateStore} for standalone mode. */
class InMemoryRoomStateStore implements RoomStateStore {
  private final Map<UUID, RoomSnapshot> byRoom = new ConcurrentHashMap<>();
  private final Map<UUID, UUID> roomBySession = new ConcurrentHashMap<>();

  @Override
  public boolean save(RoomSnapshot snapshot) {
    Objects.requireNonNull(snapshot, "snapshot");
    boolean[] saved = {false};
    byRoom.compute(
        snapshot.roomId(),
        (id, existing) -> {
          if (existing == null || snapshot.version() > existing.version()) {
            saved[0] = true;
            return snapshot;
          }
          return existing;
        });
    if (saved[0]) {
      roomBySession.put(snapshot.sessionId(), snapshot.roomId());
    }
    return saved[0];
  }

  @Override
  public Optional<RoomSnapshot> find(UUID roomId) {
    Objects.requireNonNull(roomId, "roomId");
    return Optional.ofNullable(byRoom.get(roomId));
  }

  @Override
  public Optional<RoomSnapshot> findBySessionId(UUID sessionId) {
    Objects.requireNonNull(sessionId, "sessionId");
    UUID roomId = roomBySession.get(sessionId);
    if (roomId == null) {
      return Optional.empty();
    }
    return Optional.ofNullable(byRoom.get(roomId))
        .filter(snapshot -> snapshot.sessionId().equals(sessionId));
  }

  @Override
  public List<UUID> findDueRooms(Instant now) {
    Objects.requireNonNull(now, "now");
    return byRoom.values().stream()
        .filter(
            snapshot -> snapshot.nextDeadline() != null && !snapshot.nextDeadline().isAfter(now))
        .map(RoomSnapshot::roomId)
        .sorted()
        .toList();
  }

  @Override
  public void delete(UUID roomId) {
    Objects.requireNonNull(roomId, "roomId");
    RoomSnapshot removed = byRoom.remove(roomId);
    if (removed != null) {
      roomBySession.remove(removed.sessionId(), roomId);
    }
  }
}
