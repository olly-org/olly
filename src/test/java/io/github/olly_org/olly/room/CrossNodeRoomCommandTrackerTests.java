package io.github.olly_org.olly.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.realtime.pubsub.TestPubSub;
import io.lettuce.core.RedisClient;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class CrossNodeRoomCommandTrackerTests {
  @Container
  static final GenericContainer<?> VALKEY =
      new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
          .withExposedPorts(6379);

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static RedisClient client;

  @BeforeAll
  static void startClient() {
    client = RedisClient.create("redis://" + VALKEY.getHost() + ":" + VALKEY.getMappedPort(6379));
  }

  @AfterAll
  static void stopClient() {
    if (client != null) {
      client.shutdown();
    }
  }

  @Test
  void completesCommandAcrossSeparateApiAndCoreTrackersOverValkey() {
    String prefix = "reply-" + UUID.randomUUID().toString().substring(0, 8);
    UUID commandId = UUID.randomUUID();
    UUID roomId = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();
    Instant deadline = Instant.parse("2026-12-23T12:00:00Z");
    JsonNode view = JSON.valueToTree(Map.of("phase", "VOTING", "round", 2));
    RoomCommandTracker.Outcome expected =
        new RoomCommandTracker.Outcome(roomId, sessionId, 4L, deadline, view);

    try (var apiPubSub = TestPubSub.redis(client, prefix);
        var corePubSub = TestPubSub.redis(client, prefix);
        RoomCommandTracker apiTracker = new RoomCommandTracker("api-1", apiPubSub, JSON);
        RoomCommandTracker coreTracker = new RoomCommandTracker("core-1", corePubSub, JSON)) {
      apiTracker.start();
      CompletableFuture<RoomCommandTracker.Outcome> pending = apiTracker.register(commandId);

      coreTracker.succeed(commandId, apiTracker.nodeId(), expected);

      RoomCommandTracker.Outcome actual = apiTracker.await(commandId, pending);
      assertThat(actual).isEqualTo(expected);
    }
  }

  @ParameterizedTest
  @MethodSource("domainErrors")
  void preservesTypedExceptionsAcrossNodes(RuntimeException error) {
    String prefix = "err-" + UUID.randomUUID().toString().substring(0, 8);
    UUID commandId = UUID.randomUUID();

    try (var apiPubSub = TestPubSub.redis(client, prefix);
        var corePubSub = TestPubSub.redis(client, prefix);
        RoomCommandTracker apiTracker = new RoomCommandTracker("api-1", apiPubSub, JSON);
        RoomCommandTracker coreTracker = new RoomCommandTracker("core-1", corePubSub, JSON)) {
      apiTracker.start();
      CompletableFuture<RoomCommandTracker.Outcome> pending = apiTracker.register(commandId);

      coreTracker.fail(commandId, apiTracker.nodeId(), error);

      assertThatThrownBy(() -> apiTracker.await(commandId, pending))
          .isInstanceOf(error.getClass())
          .hasMessage(error.getMessage());
    }
  }

  private static Stream<RuntimeException> domainErrors() {
    return Stream.of(
        new InvalidRoomTokenException("bad token"),
        new RoomNotFoundException("missing room"),
        new RoomStateException("already active"),
        new RoomInputException("round closed"),
        new IllegalArgumentException("blank field"),
        new IllegalStateException("unexpected failure"));
  }
}
