package io.github.olly_org.olly.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.olly_org.olly.KafkaTopics;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class InteractionLifecycleBridgeTests {
  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.1"));

  private static final JsonMapper JSON = JsonMapper.builder().build();

  @Test
  void syncsOpenedAndClosedAcrossNodesWithoutEchoOrLoop() {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    String topic = "test.interaction-events." + suffix;
    KafkaTopics topics = new KafkaTopics(KAFKA.getBootstrapServers(), 3, (short) 1);

    List<Object> apiReceived = new CopyOnWriteArrayList<>();
    List<Object> coreReceived = new CopyOnWriteArrayList<>();
    AtomicReference<InteractionLifecycleBridge> coreRef = new AtomicReference<>();

    try (InteractionLifecycleBridge apiBridge =
            new InteractionLifecycleBridge(
                KAFKA.getBootstrapServers(),
                topic,
                "lifecycle-api-" + suffix,
                "api-node",
                topics,
                apiReceived::add,
                TransactionOperations.withoutTransaction(),
                JSON);
        InteractionLifecycleBridge coreBridge =
            new InteractionLifecycleBridge(
                KAFKA.getBootstrapServers(),
                topic,
                "lifecycle-core-" + suffix,
                "core-node",
                topics,
                event -> {
                  coreReceived.add(event);
                  // Simulate Spring's AFTER_COMMIT listener firing on the replayed event to prove
                  // no re-broadcast loop occurs.
                  if (event instanceof InteractionOpened opened) {
                    coreRef.get().on(opened);
                  } else if (event instanceof InteractionClosed closed) {
                    coreRef.get().on(closed);
                  }
                },
                TransactionOperations.withoutTransaction(),
                JSON)) {
      coreRef.set(coreBridge);
      apiBridge.start();
      coreBridge.start();

      UUID interactionId = UUID.randomUUID();
      UUID sessionId = UUID.randomUUID();
      UUID tenantId = UUID.randomUUID();
      InteractionOpened opened =
          new InteractionOpened(
              interactionId,
              sessionId,
              tenantId,
              InteractionKind.QUIZ,
              Set.of("a", "b", "c"),
              Instant.parse("2026-12-23T11:00:00Z"),
              "b");
      InteractionClosed closed =
          new InteractionClosed(interactionId, tenantId, Instant.parse("2026-12-23T11:01:00Z"));

      apiBridge.on(opened);
      apiBridge.on(closed);

      await()
          .atMost(Duration.ofSeconds(15))
          .untilAsserted(() -> assertThat(coreReceived).containsExactly(opened, closed));

      // Verify originNodeId dedup and replay loop guard kept apiBridge completely quiet.
      assertThat(apiReceived).isEmpty();
    }
  }
}
