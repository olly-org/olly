package io.github.olly_org.olly.room.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.olly_org.olly.KafkaTopics;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
class KafkaRoomRouterTests extends RoomRouterContract {
  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.1"));

  private KafkaRoomRouter current;

  @Override
  protected RoomRouter createRoomRouter() {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    KafkaTopics topics = new KafkaTopics(KAFKA.getBootstrapServers(), 6, (short) 1);
    current =
        new KafkaRoomRouter(
            KAFKA.getBootstrapServers(), "test.rooms." + suffix, "group-" + suffix, topics);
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
  void partitionsRoomsExclusivelyAcrossTwoCoreInstancesInOrder() {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    String topic = "cluster.rooms." + suffix;
    String group = "cluster-rooms-" + suffix;
    KafkaTopics topics = new KafkaTopics(KAFKA.getBootstrapServers(), 6, (short) 1);

    Map<UUID, Set<String>> ownersByRoom = new ConcurrentHashMap<>();
    Map<UUID, List<String>> commandsByRoom = new ConcurrentHashMap<>();
    Set<UUID> core1Rooms = ConcurrentHashMap.newKeySet();
    Set<UUID> core2Rooms = ConcurrentHashMap.newKeySet();

    try (KafkaRoomRouter apiNode =
            new KafkaRoomRouter(KAFKA.getBootstrapServers(), topic, group, topics);
        KafkaRoomRouter core1 =
            new KafkaRoomRouter(KAFKA.getBootstrapServers(), topic, group, topics);
        KafkaRoomRouter core2 =
            new KafkaRoomRouter(KAFKA.getBootstrapServers(), topic, group, topics)) {
      core1.subscribe((roomId, payload) -> {
        core1Rooms.add(roomId);
        ownersByRoom.computeIfAbsent(roomId, _ -> ConcurrentHashMap.newKeySet()).add("core-1");
        commandsByRoom
            .computeIfAbsent(roomId, _ -> new CopyOnWriteArrayList<>())
            .add(new String(payload, StandardCharsets.UTF_8));
      });
      core2.subscribe((roomId, payload) -> {
        core2Rooms.add(roomId);
        ownersByRoom.computeIfAbsent(roomId, _ -> ConcurrentHashMap.newKeySet()).add("core-2");
        commandsByRoom
            .computeIfAbsent(roomId, _ -> new CopyOnWriteArrayList<>())
            .add(new String(payload, StandardCharsets.UTF_8));
      });

      List<UUID> rooms = IntStream.range(0, 18).mapToObj(_ -> UUID.randomUUID()).toList();
      List<String> expectedSequence = List.of("0", "1", "2", "3", "4");
      for (UUID roomId : rooms) {
        for (String seq : expectedSequence) {
          apiNode.route(roomId, seq.getBytes(StandardCharsets.UTF_8));
        }
      }

      await()
          .atMost(Duration.ofSeconds(20))
          .untilAsserted(() -> {
            assertThat(commandsByRoom).hasSize(rooms.size());
            for (UUID roomId : rooms) {
              assertThat(commandsByRoom.get(roomId)).containsExactlyElementsOf(expectedSequence);
              assertThat(ownersByRoom.get(roomId)).hasSize(1);
            }
          });

      assertThat(core1Rooms).isNotEmpty();
      assertThat(core2Rooms).isNotEmpty();
      assertThat(core1Rooms).doesNotContainAnyElementsOf(core2Rooms);
    }
  }
}
