package io.github.olly_org.olly.room.state;

import io.github.olly_org.olly.session.SessionKind;
import io.lettuce.core.Range;
import io.lettuce.core.RedisClient;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.ZRange;
import io.lettuce.core.api.StatefulRedisConnection;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link RoomStateStore} backed by Redis / Valkey. Uses atomic Lua scripts over hash-tagged keys so
 * version compare-and-set, session-to-room lookup and the sorted-set deadline index stay consistent
 * across concurrent {@code core} instances and failovers.
 */
final class RedisRoomStateStore implements RoomStateStore, AutoCloseable {
  private static final String SAVE_IF_NEWER_SCRIPT =
      """
      local current = redis.call('HGET', KEYS[1], 'version')
      if current ~= false and tonumber(ARGV[1]) <= tonumber(current) then
        return 0
      end
      local prevSession = redis.call('HGET', KEYS[1], 'sessionId')
      if prevSession ~= false and prevSession ~= ARGV[2] then
        if redis.call('HGET', KEYS[2], prevSession) == ARGV[3] then
          redis.call('HDEL', KEYS[2], prevSession)
        end
      end
      redis.call('HSET', KEYS[1], 'version', ARGV[1], 'sessionId', ARGV[2], 'snapshot', ARGV[4])
      redis.call('HSET', KEYS[2], ARGV[2], ARGV[3])
      if ARGV[5] == '' then
        redis.call('ZREM', KEYS[3], ARGV[3])
      else
        redis.call('ZADD', KEYS[3], tonumber(ARGV[5]), ARGV[3])
      end
      return 1
      """;

  private static final String DELETE_SCRIPT =
      """
      local sessionId = redis.call('HGET', KEYS[1], 'sessionId')
      redis.call('DEL', KEYS[1])
      redis.call('ZREM', KEYS[3], ARGV[1])
      if sessionId ~= false and redis.call('HGET', KEYS[2], sessionId) == ARGV[1] then
        redis.call('HDEL', KEYS[2], sessionId)
      end
      return 1
      """;

  private final String stateKeyPrefix;
  private final String sessionsKey;
  private final String deadlinesKey;
  private final StatefulRedisConnection<String, String> connection;
  private final JsonMapper json;

  RedisRoomStateStore(RedisClient client, String keyPrefix, JsonMapper json) {
    String base = keyPrefix + ":{rooms}:";
    this.stateKeyPrefix = base + "state:";
    this.sessionsKey = base + "sessions";
    this.deadlinesKey = base + "deadlines";
    this.connection = client.connect();
    this.json = json;
  }

  @Override
  public boolean save(RoomSnapshot snapshot) {
    Objects.requireNonNull(snapshot, "snapshot");
    String roomId = snapshot.roomId().toString();
    String sessionId = snapshot.sessionId().toString();
    String payload = json.writeValueAsString(SnapshotRecord.from(snapshot));
    String deadlineScore =
        snapshot.nextDeadline() == null
            ? ""
            : Long.toString(snapshot.nextDeadline().toEpochMilli());
    Long saved =
        connection
            .sync()
            .eval(
                SAVE_IF_NEWER_SCRIPT,
                ScriptOutputType.INTEGER,
                new String[] {roomKey(snapshot.roomId()), sessionsKey, deadlinesKey},
                Long.toString(snapshot.version()),
                sessionId,
                roomId,
                payload,
                deadlineScore);
    return Long.valueOf(1L).equals(saved);
  }

  @Override
  public Optional<RoomSnapshot> find(UUID roomId) {
    Objects.requireNonNull(roomId, "roomId");
    String payload = connection.sync().hget(roomKey(roomId), "snapshot");
    if (payload == null) {
      return Optional.empty();
    }
    return Optional.of(json.readValue(payload, SnapshotRecord.class).toSnapshot());
  }

  @Override
  public Optional<RoomSnapshot> findBySessionId(UUID sessionId) {
    Objects.requireNonNull(sessionId, "sessionId");
    String roomId = connection.sync().hget(sessionsKey, sessionId.toString());
    if (roomId == null) {
      return Optional.empty();
    }
    return find(UUID.fromString(roomId)).filter(snapshot -> snapshot.sessionId().equals(sessionId));
  }

  @Override
  public List<UUID> findDueRooms(Instant now) {
    Objects.requireNonNull(now, "now");
    Range<Double> range =
        Range.from(
            Range.Boundary.unbounded(), Range.Boundary.including((double) now.toEpochMilli()));
    return connection.sync().zrange(deadlinesKey, ZRange.byScore(range)).stream()
        .map(UUID::fromString)
        .sorted()
        .toList();
  }

  @Override
  public void delete(UUID roomId) {
    Objects.requireNonNull(roomId, "roomId");
    connection
        .sync()
        .eval(
            DELETE_SCRIPT,
            ScriptOutputType.INTEGER,
            new String[] {roomKey(roomId), sessionsKey, deadlinesKey},
            roomId.toString());
  }

  private String roomKey(UUID roomId) {
    return stateKeyPrefix + roomId;
  }

  @Override
  public void close() {
    connection.close();
  }

  private record SnapshotRecord(
      UUID roomId,
      UUID sessionId,
      UUID tenantId,
      String kind,
      long version,
      byte[] state,
      Instant nextDeadline,
      Instant updatedAt) {

    static SnapshotRecord from(RoomSnapshot snapshot) {
      return new SnapshotRecord(
          snapshot.roomId(),
          snapshot.sessionId(),
          snapshot.tenantId(),
          snapshot.kind().id(),
          snapshot.version(),
          snapshot.state(),
          snapshot.nextDeadline(),
          snapshot.updatedAt());
    }

    RoomSnapshot toSnapshot() {
      return new RoomSnapshot(
          roomId,
          sessionId,
          tenantId,
          new SessionKind(kind),
          version,
          state,
          nextDeadline,
          updatedAt);
    }
  }
}
