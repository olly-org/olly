package io.github.olly_org.olly.realtime.pubsub;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.lettuce.core.RedisClient;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class RedisPubSubTests extends PubSubContract {
  @Container
  static final GenericContainer<?> VALKEY =
      new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
          .withExposedPorts(6379);

  private static RedisClient client;
  private RedisPubSub current;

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

  @Override
  protected PubSub createPubSub() {
    current = new RedisPubSub(client, "test-" + UUID.randomUUID().toString().substring(0, 8));
    return current;
  }

  @AfterEach
  void tearDown() {
    if (current != null) {
      current.close();
      current = null;
    }
  }

  @Test
  void fansOutAcrossSeparateInstancesSharingValkey() {
    String prefix = "cluster-" + UUID.randomUUID().toString().substring(0, 8);
    List<String> receivedOnGateway = new CopyOnWriteArrayList<>();

    try (RedisPubSub core = new RedisPubSub(client, prefix);
        RedisPubSub gateway = new RedisPubSub(client, prefix)) {
      gateway.subscribe(
          "interactions/42/tally", bytes -> receivedOnGateway.add(new String(bytes, UTF_8)));

      core.publish("interactions/42/tally", "{\"seq\":1}".getBytes(UTF_8));

      await().untilAsserted(() -> assertThat(receivedOnGateway).containsExactly("{\"seq\":1}"));
    }
  }
}
