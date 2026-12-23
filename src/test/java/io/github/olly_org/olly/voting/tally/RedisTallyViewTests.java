package io.github.olly_org.olly.voting.tally;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.RedisClient;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class RedisTallyViewTests extends TallyViewContract {
  @Container
  static final GenericContainer<?> VALKEY =
      new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
          .withExposedPorts(6379);

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static RedisClient client;
  private RedisTallyView current;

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
  protected TallyView createTallyView() {
    current =
        new RedisTallyView(client, "test-" + UUID.randomUUID().toString().substring(0, 8), JSON);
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
  void keepsHighestSequenceUnderConcurrentOutOfOrderWriters() throws Exception {
    String prefix = "cluster-" + UUID.randomUUID().toString().substring(0, 8);
    UUID interactionId = UUID.randomUUID();
    List<Long> sequences = new ArrayList<>();
    for (long seq = 1; seq <= 40; seq++) {
      sequences.add(seq);
    }
    Collections.shuffle(sequences);

    try (RedisTallyView writerA = new RedisTallyView(client, prefix, JSON);
        RedisTallyView writerB = new RedisTallyView(client, prefix, JSON);
        var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      CountDownLatch start = new CountDownLatch(1);
      List<Future<?>> futures = new ArrayList<>();
      for (int i = 0; i < sequences.size(); i++) {
        long seq = sequences.get(i);
        RedisTallyView writer = (i % 2 == 0) ? writerA : writerB;
        futures.add(
            pool.submit(() -> {
              try {
                start.await();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              writer.put(new TallySnapshot(interactionId, seq, Map.of("a", seq)));
            }));
      }
      start.countDown();
      for (Future<?> future : futures) {
        future.get();
      }

      // Duplicate highest seq must not overwrite newer data either.
      writerA.put(new TallySnapshot(interactionId, 40L, Map.of("a", 0L)));

      assertThat(writerB.latest(interactionId))
          .hasValue(new TallySnapshot(interactionId, 40L, Map.of("a", 40L)));
    }
  }
}
