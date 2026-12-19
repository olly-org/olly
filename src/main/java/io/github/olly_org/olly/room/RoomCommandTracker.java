package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** Correlates routed room commands with their outcomes on the calling node. */
@Component
class RoomCommandTracker {
  private static final long TIMEOUT_SECONDS = 5;

  private final Map<UUID, CompletableFuture<Outcome>> pending = new ConcurrentHashMap<>();

  CompletableFuture<Outcome> register(UUID commandId) {
    CompletableFuture<Outcome> future = new CompletableFuture<>();
    pending.put(commandId, future);
    return future;
  }

  void succeed(UUID commandId, Outcome outcome) {
    CompletableFuture<Outcome> future = pending.remove(commandId);
    if (future != null) {
      future.complete(outcome);
    }
  }

  void fail(UUID commandId, RuntimeException error) {
    CompletableFuture<Outcome> future = pending.remove(commandId);
    if (future != null) {
      future.completeExceptionally(error);
    }
  }

  void cancel(UUID commandId) {
    pending.remove(commandId);
  }

  Outcome await(UUID commandId, CompletableFuture<Outcome> future) {
    try {
      return future.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    } catch (ExecutionException e) {
      if (e.getCause() instanceof RuntimeException runtime) {
        throw runtime;
      }
      throw new IllegalStateException("Room command failed.", e.getCause());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while waiting for room command.", e);
    } catch (TimeoutException e) {
      throw new IllegalStateException("Timed out waiting for room command to complete.", e);
    } finally {
      pending.remove(commandId);
    }
  }

  record Outcome(UUID roomId, UUID sessionId, long version, Instant nextDeadline, JsonNode view) {}
}
