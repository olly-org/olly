package io.github.olly_org.olly.voting.tally;

import io.lettuce.core.RedisClient;
import io.lettuce.core.ScriptOutputType;
import io.lettuce.core.api.StatefulRedisConnection;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link TallyView} adapter backed by Redis / Valkey. Uses an atomic Lua script so snapshots with a
 * lower or equal sequence number never overwrite newer counts across concurrent writers.
 */
final class RedisTallyView implements TallyView, AutoCloseable {
  private static final String PUT_IF_NEWER_SCRIPT =
      """
      local current = redis.call('HGET', KEYS[1], 'seq')
      if current == false or tonumber(ARGV[1]) > tonumber(current) then
        redis.call('HSET', KEYS[1], 'seq', ARGV[1], 'snapshot', ARGV[2])
        return 1
      end
      return 0
      """;

  private final String keyPrefix;
  private final StatefulRedisConnection<String, String> connection;
  private final JsonMapper json;

  RedisTallyView(RedisClient client, String keyPrefix, JsonMapper json) {
    this.keyPrefix = keyPrefix + ":tally:";
    this.connection = client.connect();
    this.json = json;
  }

  @Override
  public void put(TallySnapshot snapshot) {
    String key = key(snapshot.interactionId());
    String payload = json.writeValueAsString(snapshot);
    connection
        .sync()
        .eval(
            PUT_IF_NEWER_SCRIPT,
            ScriptOutputType.INTEGER,
            new String[] {key},
            Long.toString(snapshot.seq()),
            payload);
  }

  @Override
  public Optional<TallySnapshot> latest(UUID interactionId) {
    String payload = connection.sync().hget(key(interactionId), "snapshot");
    if (payload == null) {
      return Optional.empty();
    }
    return Optional.of(json.readValue(payload, TallySnapshot.class));
  }

  private String key(UUID interactionId) {
    return keyPrefix + interactionId;
  }

  @Override
  public void close() {
    connection.close();
  }
}
