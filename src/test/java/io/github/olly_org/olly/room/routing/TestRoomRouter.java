package io.github.olly_org.olly.room.routing;

/** Factory for unit tests outside this package. */
public final class TestRoomRouter {
  private TestRoomRouter() {}

  public static RoomRouter local() {
    return new LocalRoomRouter();
  }
}
