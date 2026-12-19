package io.github.olly_org.olly.room.routing;

import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Routes room commands to the single instance that owns the room and delivers them in order, one at
 * a time per room.
 */
public interface RoomRouter {
  /** Routes one serialized command for a room. Different rooms may run concurrently. */
  void route(UUID roomId, byte[] command);

  /**
   * Registers a handler that receives routed commands for rooms owned by this instance. A handler
   * that throws doesn't stop delivery to other handlers or later commands.
   */
  Subscription subscribe(BiConsumer<UUID, byte[]> handler);

  /** Stops delivering commands to one handler. */
  interface Subscription extends AutoCloseable {
    @Override
    void close();
  }
}
