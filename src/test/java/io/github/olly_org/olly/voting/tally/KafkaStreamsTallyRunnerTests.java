package io.github.olly_org.olly.voting.tally;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.olly_org.olly.KafkaTopics;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.voting.ingest.Vote;
import io.github.olly_org.olly.voting.ingest.VoteJson;
import io.github.olly_org.olly.voting.stage.TestRecipes;
import io.lettuce.core.RedisClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class KafkaStreamsTallyRunnerTests {
  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.1"));

  @Container
  static final GenericContainer<?> VALKEY =
      new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
          .withExposedPorts(6379);

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static RedisClient redisClient;

  @BeforeAll
  static void startRedis() {
    redisClient =
        RedisClient.create("redis://" + VALKEY.getHost() + ":" + VALKEY.getMappedPort(6379));
  }

  @AfterAll
  static void stopRedis() {
    if (redisClient != null) {
      redisClient.shutdown();
    }
  }

  @Test
  void mergesMultiPartitionVotesDeduplicatesRetriesAndPublishesToValkeyAndPubSub()
      throws Exception {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    String votesTopic = "streams.votes." + suffix;
    String appId = "streams-app-" + suffix;
    KafkaTopics topics = new KafkaTopics(KAFKA.getBootstrapServers(), 6, (short) 1);
    UUID interactionId = UUID.randomUUID();
    List<TallySnapshot> streamed = new CopyOnWriteArrayList<>();

    PubSub recordingPubSub =
        new PubSub() {
          @Override
          public void publish(String channel, byte[] payload) {
            if (channel.equals(TallySnapshot.channel(interactionId))) {
              streamed.add(JSON.readValue(payload, TallySnapshot.class));
            }
          }

          @Override
          public Subscription subscribe(String channel, Consumer<byte[]> listener) {
            return () -> {};
          }
        };

    try (RedisTallyView tallyView = new RedisTallyView(redisClient, "kstreams-" + suffix, JSON);
        KafkaProducer<String, byte[]> producer = producer()) {
      SimpleMeterRegistry meters = new SimpleMeterRegistry();
      KafkaStreamsTallyRunner runner =
          new KafkaStreamsTallyRunner(
              KAFKA.getBootstrapServers(),
              votesTopic,
              appId,
              (short) 1,
              topics,
              TestRecipes.builtIn(),
              tallyView,
              recordingPubSub,
              JSON,
              meters);
      runner.start();
      try {
        runner.on(
            new InteractionOpened(
                interactionId,
                UUID.randomUUID(),
                UUID.randomUUID(),
                InteractionKind.POLL,
                Set.of("red", "blue", "green"),
                Instant.now(),
                null));

        assertThat(tallyView.latest(interactionId))
            .contains(
                new TallySnapshot(interactionId, 1L, Map.of("red", 0L, "blue", 0L, "green", 0L)));

        // 30 distinct participants spread across all 6 Kafka partitions: 12 red, 18 blue.
        List<UUID> blueVoters = new ArrayList<>();
        List<Vote> retries = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
          UUID participant = UUID.randomUUID();
          String choice = (i < 12) ? "red" : "blue";
          if ("blue".equals(choice)) {
            blueVoters.add(participant);
          }
          Vote vote =
              new Vote(
                  UUID.randomUUID(),
                  interactionId,
                  InteractionKind.POLL,
                  participant,
                  choice,
                  Instant.now());
          if (i < 5) {
            retries.add(vote);
          }
          send(producer, votesTopic, vote);
        }
        // Re-send 5 duplicate voteIds (must be ignored).
        for (Vote retry : retries) {
          send(producer, votesTopic, retry);
        }
        // 4 blue voters switch to red -> final: 16 red, 14 blue, 0 green.
        for (int i = 0; i < 4; i++) {
          send(
              producer,
              votesTopic,
              new Vote(
                  UUID.randomUUID(),
                  interactionId,
                  InteractionKind.POLL,
                  blueVoters.get(i),
                  "red",
                  Instant.now()));
        }
        producer.flush();

        Map<String, Long> expected = Map.of("red", 16L, "blue", 14L, "green", 0L);
        await()
            .atMost(Duration.ofSeconds(30))
            .untilAsserted(() -> {
              assertThat(tallyView.latest(interactionId))
                  .hasValueSatisfying(snapshot -> {
                    assertThat(snapshot.seq()).isGreaterThanOrEqualTo(2L);
                    assertThat(snapshot.counts()).isEqualTo(expected);
                  });
              assertThat(streamed).isNotEmpty();
              assertThat(streamed.getLast().counts()).isEqualTo(expected);
            });

        assertThat(meters.get("olly.tally.snapshots").counter().count()).isGreaterThanOrEqualTo(2);
      } finally {
        runner.stop();
      }
    }
  }

  private static KafkaProducer<String, byte[]> producer() {
    Properties props = new Properties();
    props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
    props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
    props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class.getName());
    props.put(ProducerConfig.ACKS_CONFIG, "all");
    props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
    return new KafkaProducer<>(props);
  }

  private static void send(KafkaProducer<String, byte[]> producer, String topic, Vote vote)
      throws Exception {
    producer
        .send(
            new ProducerRecord<>(
                topic, vote.participantId().toString(), VoteJson.write(JSON, vote)))
        .get();
  }
}
