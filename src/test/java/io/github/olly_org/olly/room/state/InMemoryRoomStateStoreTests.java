package io.github.olly_org.olly.room.state;

class InMemoryRoomStateStoreTests extends RoomStateStoreContract {
  @Override
  protected RoomStateStore createRoomStateStore() {
    return new InMemoryRoomStateStore();
  }
}
