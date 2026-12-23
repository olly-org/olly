package io.github.olly_org.olly.room;

import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Correlates routed room commands with their outcomes. When the caller and the authoritative {@code
 * core} owner run in the same instance, futures complete directly in memory; across cluster nodes,
 * replies flow over {@link PubSub} on {@code rooms/replies/{nodeId}} preserving typed domain
 * exceptions.
 */
@Component
class RoomCommandTracker implements SmartLifecycle, AutoCloseable {
  private static final long TIMEOUT_SECONDS = 15;
  private static final String REPLY_CHANNEL_PREFIX = "rooms/replies/";

  private static final String ERR_INVALID_TOKEN = "INVALID_ROOM_TOKEN";
  private static final String ERR_NOT_FOUND = "ROOM_NOT_FOUND";
  private static final String ERR_STATE = "ROOM_STATE";
  private static final String ERR_INPUT = "ROOM_INPUT";
  private static final String ERR_ILLEGAL_ARGUMENT = "ILLEGAL_ARGUMENT";
  private static final String ERR_INTERNAL = "INTERNAL";

  private final String nodeId;
  private final PubSub pubSub;
  private final JsonMapper json;
  private final Map<UUID, CompletableFuture<Outcome>> pending = new ConcurrentHashMap<>();
  private volatile PubSub.Subscription replySubscription;

  @Autowired
  RoomCommandTracker(PubSub pubSub, JsonMapper json) {
    this(Ids.newId().toString(), pubSub, json);
  }

  RoomCommandTracker() {
    this("local", null, null);
  }

  RoomCommandTracker(String nodeId, PubSub pubSub, JsonMapper json) {
    this.nodeId = nodeId;
    this.pubSub = pubSub;
    this.json = json;
  }

  String nodeId() {
    return nodeId;
  }

  @Override
  public synchronized void start() {
    if (pubSub != null && replySubscription == null) {
      replySubscription = pubSub.subscribe(replyChannel(nodeId), this::handleRemoteReply);
    }
  }

  @Override
  public synchronized void stop() {
    if (replySubscription != null) {
      replySubscription.close();
      replySubscription = null;
    }
  }

  @Override
  public boolean isRunning() {
    return replySubscription != null;
  }

  @Override
  public void close() {
    stop();
  }

  CompletableFuture<Outcome> register(UUID commandId) {
    if (pubSub != null && replySubscription == null) {
      start();
    }
    CompletableFuture<Outcome> future = new CompletableFuture<>();
    pending.put(commandId, future);
    return future;
  }

  void succeed(UUID commandId, Outcome outcome) {
    succeed(commandId, null, outcome);
  }

  void succeed(UUID commandId, String replyTo, Outcome outcome) {
    if (isLocal(replyTo)) {
      succeedLocal(commandId, outcome);
      return;
    }
    pubSub.publish(
        replyChannel(replyTo), json.writeValueAsBytes(CommandReply.success(commandId, outcome)));
  }

  void fail(UUID commandId, RuntimeException error) {
    fail(commandId, null, error);
  }

  void fail(UUID commandId, String replyTo, RuntimeException error) {
    if (isLocal(replyTo)) {
      failLocal(commandId, error);
      return;
    }
    pubSub.publish(
        replyChannel(replyTo), json.writeValueAsBytes(CommandReply.failure(commandId, error)));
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

  private boolean isLocal(String replyTo) {
    return pubSub == null || replyTo == null || replyTo.equals(nodeId);
  }

  private void succeedLocal(UUID commandId, Outcome outcome) {
    CompletableFuture<Outcome> future = pending.remove(commandId);
    if (future != null) {
      future.complete(outcome);
    }
  }

  private void failLocal(UUID commandId, RuntimeException error) {
    CompletableFuture<Outcome> future = pending.remove(commandId);
    if (future != null) {
      future.completeExceptionally(error);
    }
  }

  private void handleRemoteReply(byte[] payload) {
    CommandReply reply = json.readValue(payload, CommandReply.class);
    if (reply.errorType() == null) {
      succeedLocal(reply.commandId(), reply.outcome());
    } else {
      failLocal(reply.commandId(), toException(reply.errorType(), reply.errorMessage()));
    }
  }

  private static String replyChannel(String targetNodeId) {
    return REPLY_CHANNEL_PREFIX + targetNodeId;
  }

  private static String errorTypeFor(RuntimeException error) {
    if (error instanceof InvalidRoomTokenException) {
      return ERR_INVALID_TOKEN;
    }
    if (error instanceof RoomNotFoundException) {
      return ERR_NOT_FOUND;
    }
    if (error instanceof RoomStateException) {
      return ERR_STATE;
    }
    if (error instanceof RoomInputException) {
      return ERR_INPUT;
    }
    if (error instanceof IllegalArgumentException) {
      return ERR_ILLEGAL_ARGUMENT;
    }
    return ERR_INTERNAL;
  }

  private static RuntimeException toException(String errorType, String message) {
    String msg = message == null ? "Room command failed." : message;
    return switch (errorType) {
      case ERR_INVALID_TOKEN -> new InvalidRoomTokenException(msg);
      case ERR_NOT_FOUND -> new RoomNotFoundException(msg);
      case ERR_STATE -> new RoomStateException(msg);
      case ERR_INPUT -> new RoomInputException(msg);
      case ERR_ILLEGAL_ARGUMENT -> new IllegalArgumentException(msg);
      default -> new IllegalStateException(msg);
    };
  }

  record Outcome(UUID roomId, UUID sessionId, long version, Instant nextDeadline, JsonNode view) {}

  private record CommandReply(
      UUID commandId, Outcome outcome, String errorType, String errorMessage) {
    static CommandReply success(UUID commandId, Outcome outcome) {
      return new CommandReply(commandId, outcome, null, null);
    }

    static CommandReply failure(UUID commandId, RuntimeException error) {
      return new CommandReply(commandId, null, errorTypeFor(error), error.getMessage());
    }
  }
}
