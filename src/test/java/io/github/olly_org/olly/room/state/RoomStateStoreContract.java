package io.github.olly_org.olly.room.state;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.session.SessionKind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public abstract class RoomStateStoreContract {
  private static final Instant T0 = Instant.parse("2026-12-19T00:00:00Z");

  private RoomStateStore store;

  protected abstract RoomStateStore createRoomStateStore();

  @BeforeEach
  void setUp() {
    store = createRoomStateStore();
  }

  @Test
  void isEmptyForUnknownRoomOrSession() {
    assertThat(store.find(UUID.randomUUID())).isEmpty();
    assertThat(store.findBySessionId(UUID.randomUUID())).isEmpty();
  }

  @Test
  void storesNewerVersionsAndIgnoresStaleSnapshots() {
    UUID roomId = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();
    RoomSnapshot v1 = snapshot(roomId, sessionId, 1, "v1", null);
    RoomSnapshot v2 = snapshot(roomId, sessionId, 2, "v2", T0.plusSeconds(30));

    assertThat(store.save(v1)).isTrue();
    assertThat(store.save(v2)).isTrue();
    assertThat(store.save(v1)).isFalse();
    assertThat(store.save(v2)).isFalse();

    assertThat(store.find(roomId)).contains(v2);
    assertThat(store.findBySessionId(sessionId)).contains(v2);
  }

  @Test
  void tracksRoomsWhoseAbsoluteDeadlineIsDue() {
    UUID duePast = UUID.randomUUID();
    UUID dueNow = UUID.randomUUID();
    UUID future = UUID.randomUUID();
    UUID noDeadline = UUID.randomUUID();

    store.save(snapshot(duePast, UUID.randomUUID(), 1, "a", T0.minusSeconds(1)));
    store.save(snapshot(dueNow, UUID.randomUUID(), 1, "b", T0));
    store.save(snapshot(future, UUID.randomUUID(), 1, "c", T0.plusSeconds(1)));
    store.save(snapshot(noDeadline, UUID.randomUUID(), 1, "d", null));

    assertThat(store.findDueRooms(T0)).containsExactlyInAnyOrder(duePast, dueNow);

    store.save(snapshot(duePast, UUID.randomUUID(), 2, "a2", T0.plusSeconds(60)));
    assertThat(store.findDueRooms(T0)).containsExactly(dueNow);
  }

  @Test
  void deletesRoomFromAllLookups() {
    UUID roomId = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();
    store.save(snapshot(roomId, sessionId, 1, "state", T0.minusSeconds(5)));

    store.delete(roomId);

    assertThat(store.find(roomId)).isEmpty();
    assertThat(store.findBySessionId(sessionId)).isEmpty();
    assertThat(store.findDueRooms(T0)).doesNotContain(roomId);
  }

  private static RoomSnapshot snapshot(
      UUID roomId, UUID sessionId, long version, String state, Instant deadline) {
    return new RoomSnapshot(
        roomId,
        sessionId,
        TenantContext.DEFAULT_TENANT_ID,
        SessionKind.PROMPT,
        version,
        state.getBytes(StandardCharsets.UTF_8),
        deadline,
        T0);
  }
}
