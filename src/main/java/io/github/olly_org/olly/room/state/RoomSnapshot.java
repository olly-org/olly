package io.github.olly_org.olly.room.state;

import io.github.olly_org.olly.session.SessionKind;
import java.time.Instant;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Immutable snapshot of a room's authoritative state after a transition.
 *
 * @param version monotonically increasing transition number starting at 1
 * @param state serialized room and game state bytes
 * @param nextDeadline absolute instant when the room next needs a tick, or null if none
 */
public record RoomSnapshot(
    UUID roomId,
    UUID sessionId,
    UUID tenantId,
    SessionKind kind,
    long version,
    byte[] state,
    Instant nextDeadline,
    Instant updatedAt) {
  public RoomSnapshot {
    Objects.requireNonNull(roomId, "roomId");
    Objects.requireNonNull(sessionId, "sessionId");
    Objects.requireNonNull(tenantId, "tenantId");
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(state, "state");
    Objects.requireNonNull(updatedAt, "updatedAt");
    if (version < 1) {
      throw new IllegalArgumentException("Snapshot version must be at least 1.");
    }
    state = state.clone();
  }

  @Override
  public byte[] state() {
    return state.clone();
  }

  public Optional<Instant> deadline() {
    return Optional.ofNullable(nextDeadline);
  }

  @Override
  public boolean equals(Object other) {
    return other instanceof RoomSnapshot snapshot
        && version == snapshot.version
        && roomId.equals(snapshot.roomId)
        && sessionId.equals(snapshot.sessionId)
        && tenantId.equals(snapshot.tenantId)
        && kind.equals(snapshot.kind)
        && Arrays.equals(state, snapshot.state)
        && Objects.equals(nextDeadline, snapshot.nextDeadline)
        && updatedAt.equals(snapshot.updatedAt);
  }

  @Override
  public int hashCode() {
    int result = Objects.hash(roomId, sessionId, tenantId, kind, version, nextDeadline, updatedAt);
    return 31 * result + Arrays.hashCode(state);
  }
}
