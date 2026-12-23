package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.RedisClient;
import java.net.ServerSocket;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class ClusterHealthIndicatorTests {
  @Container
  static final GenericContainer<?> VALKEY =
      new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
          .withExposedPorts(6379);

  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.1"));

  @Test
  void redisHealthIndicatorReportsUpAndDown() throws Exception {
    RedisClient upClient =
        RedisClient.create("redis://" + VALKEY.getHost() + ":" + VALKEY.getMappedPort(6379));
    try {
      Health up = new RedisHealthIndicator(upClient).health();
      assertThat(up.getStatus()).isEqualTo(Status.UP);
      assertThat(up.getDetails()).containsEntry("ping", "PONG");
    } finally {
      upClient.shutdown();
    }

    int closedPort = unusedPort();
    RedisClient downClient = RedisClient.create("redis://127.0.0.1:" + closedPort);
    try {
      Health down = new RedisHealthIndicator(downClient).health();
      assertThat(down.getStatus()).isEqualTo(Status.DOWN);
    } finally {
      downClient.shutdown();
    }
  }

  @Test
  void kafkaHealthIndicatorReportsUpAndDown() throws Exception {
    Health up = new KafkaHealthIndicator(KAFKA.getBootstrapServers()).health();
    assertThat(up.getStatus()).isEqualTo(Status.UP);
    assertThat(up.getDetails()).containsEntry("nodes", 1);

    int closedPort = unusedPort();
    Health down = new KafkaHealthIndicator("127.0.0.1:" + closedPort).health();
    assertThat(down.getStatus()).isEqualTo(Status.DOWN);
  }

  private static int unusedPort() throws Exception {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    }
  }
}
