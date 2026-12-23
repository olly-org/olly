package io.github.olly_org.olly.room.state;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.session.SessionKind;
import io.lettuce.core.RedisClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
class RedisRoomStateStoreTests extends RoomStateStoreContract {
  private static final Instant T0 = Instant.parse("2026-12-23T00:00:00Z");

  @Container
  static final GenericContainer<?> VALKEY =
      new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
          .withExposedPorts(6379);

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static RedisClient client;
  private RedisRoomStateStore current;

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
  protected RoomStateStore createRoomStateStore() {
    current =
        new RedisRoomStateStore(
            client, "test-" + UUID.randomUUID().toString().substring(0, 8), JSON);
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
  void keepsHighestVersionUnderConcurrentWritersAcrossInstances() throws Exception {
    String prefix = "cluster-" + UUID.randomUUID().toString().substring(0, 8);
    UUID roomId = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();
    List<Long> versions = new ArrayList<>();
    for (long version = 1; version <= 40; version++) {
      versions.add(version);
    }
    Collections.shuffle(versions);

    try (RedisRoomStateStore nodeA = new RedisRoomStateStore(client, prefix, JSON);
        RedisRoomStateStore nodeB = new RedisRoomStateStore(client, prefix, JSON);
        var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      CountDownLatch start = new CountDownLatch(1);
      List<Future<?>> futures = new ArrayList<>();
      for (int i = 0; i < versions.size(); i++) {
        long version = versions.get(i);
        RedisRoomStateStore writer = (i % 2 == 0) ? nodeA : nodeB;
        futures.add(
            pool.submit(() -> {
              try {
                start.await();
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              }
              writer.save(
                  new RoomSnapshot(
                      roomId,
                      sessionId,
                      TenantContext.DEFAULT_TENANT_ID,
                      SessionKind.PROMPT,
                      version,
                      ("v" + version).getBytes(StandardCharsets.UTF_8),
                      T0.plusSeconds(version),
                      T0));
            }));
      }
      start.countDown();
      for (Future<?> future : futures) {
        future.get();
      }

      RoomSnapshot expected =
          new RoomSnapshot(
              roomId,
              sessionId,
              TenantContext.DEFAULT_TENANT_ID,
              SessionKind.PROMPT,
              40L,
              "v40".getBytes(StandardCharsets.UTF_8),
              T0.plusSeconds(40),
              T0);
      assertThat(nodeB.find(roomId)).contains(expected);
      assertThat(nodeB.findBySessionId(sessionId)).contains(expected);
      assertThat(nodeA.save(expected)).isFalse();
      assertThat(nodeB.findDueRooms(T0.plusSeconds(39))).doesNotContain(roomId);
      assertThat(nodeB.findDueRooms(T0.plusSeconds(40))).containsExactly(roomId);
    }
  }

  @Test
  void clearsDeadlineFromIndexWhenLaterVersionHasNoDeadline() {
    String prefix = "deadline-" + UUID.randomUUID().toString().substring(0, 8);
    UUID roomId = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();

    try (RedisRoomStateStore store = new RedisRoomStateStore(client, prefix, JSON)) {
      RoomSnapshot withDeadline =
          new RoomSnapshot(
              roomId,
              sessionId,
              TenantContext.DEFAULT_TENANT_ID,
              SessionKind.PROMPT,
              1L,
              "round-1".getBytes(StandardCharsets.UTF_8),
              T0.minusSeconds(1),
              T0);
      RoomSnapshot finished =
          new RoomSnapshot(
              roomId,
              sessionId,
              TenantContext.DEFAULT_TENANT_ID,
              SessionKind.PROMPT,
              2L,
              "finished".getBytes(StandardCharsets.UTF_8),
              null,
              T0);

      assertThat(store.save(withDeadline)).isTrue();
      assertThat(store.findDueRooms(T0)).containsExactly(roomId);

      assertThat(store.save(finished)).isTrue();
      assertThat(store.findDueRooms(T0)).isEmpty();
      assertThat(store.find(roomId)).contains(finished);
    }
  }
}
