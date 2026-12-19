package io.github.olly_org.olly.room.state;

/** Factory for unit tests outside this package. */
public final class TestRoomStateStore {
  private TestRoomStateStore() {}

  public static RoomStateStore inMemory() {
    return new InMemoryRoomStateStore();
  }
}
