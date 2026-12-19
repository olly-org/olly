package io.github.olly_org.olly.room.routing;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * In-process {@link RoomRouter} for standalone mode. Striped per-room locks serialize commands for
 * the same room while letting different rooms proceed concurrently without unbounded lock storage.
 */
class LocalRoomRouter implements RoomRouter {
  private static final Logger logger = LoggerFactory.getLogger(LocalRoomRouter.class);
  private static final int STRIPES = 1024;

  private final Object[] locks = new Object[STRIPES];
  private final List<BiConsumer<UUID, byte[]>> handlers = new CopyOnWriteArrayList<>();

  LocalRoomRouter() {
    for (int i = 0; i < locks.length; i++) {
      locks[i] = new Object();
    }
  }

  @Override
  public void route(UUID roomId, byte[] command) {
    Objects.requireNonNull(roomId, "roomId");
    Objects.requireNonNull(command, "command");
    byte[] copy = command.clone();
    synchronized (locks[Math.floorMod(roomId.hashCode(), locks.length)]) {
      for (BiConsumer<UUID, byte[]> handler : handlers) {
        try {
          handler.accept(roomId, copy.clone());
        } catch (RuntimeException e) {
          logger.warn("Room router handler failed for room {}", roomId, e);
        }
      }
    }
  }

  @Override
  public Subscription subscribe(BiConsumer<UUID, byte[]> handler) {
    Objects.requireNonNull(handler, "handler");
    handlers.add(handler);
    return () -> handlers.remove(handler);
  }
}
