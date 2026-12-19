package io.github.olly_org.olly.room.routing;

class LocalRoomRouterTests extends RoomRouterContract {
  @Override
  protected RoomRouter createRoomRouter() {
    return new LocalRoomRouter();
  }
}
