package io.github.olly_org.olly.voting.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.olly_org.olly.KafkaTopics;
import io.github.olly_org.olly.session.InteractionKind;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class KafkaVoteLogTests extends VoteLogContract {
  @Container
  static final KafkaContainer KAFKA =
      new KafkaContainer(DockerImageName.parse("apache/kafka-native:3.8.1"));

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private KafkaVoteLog current;

  @Override
  protected VoteLog createVoteLog() {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    KafkaTopics topics = new KafkaTopics(KAFKA.getBootstrapServers(), 6, (short) 1);
    current =
        new KafkaVoteLog(
            KAFKA.getBootstrapServers(), "test.votes." + suffix, "group-" + suffix, topics, JSON);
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
  void deliversVotesFromProducerOnlyNodeToSeparateConsumerNode() {
    String suffix = UUID.randomUUID().toString().substring(0, 8);
    String topic = "cluster.votes." + suffix;
    String group = "cluster-group-" + suffix;
    KafkaTopics topics = new KafkaTopics(KAFKA.getBootstrapServers(), 6, (short) 1);
    List<Vote> received = new CopyOnWriteArrayList<>();

    try (KafkaVoteLog apiNode =
            new KafkaVoteLog(KAFKA.getBootstrapServers(), topic, group, topics, JSON);
        KafkaVoteLog coreNode =
            new KafkaVoteLog(KAFKA.getBootstrapServers(), topic, group, topics, JSON)) {
      coreNode.subscribe(received::add);
      Vote vote =
          new Vote(
              UUID.randomUUID(),
              UUID.randomUUID(),
              InteractionKind.QUIZ,
              UUID.randomUUID(),
              "answer-b",
              Instant.now());

      apiNode.append(vote);

      await()
          .atMost(Duration.ofSeconds(15))
          .untilAsserted(() -> assertThat(received).containsExactly(vote));
    }
  }
}
