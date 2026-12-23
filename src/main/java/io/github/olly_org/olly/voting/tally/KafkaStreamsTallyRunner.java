package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.KafkaTopics;
import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.OllyProperties.EventLogSettings.KafkaSettings;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.voting.InteractionResultFinalized;
import io.github.olly_org.olly.voting.stage.Recipes;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs {@link VoteStreamsTopology} on {@code core} instances when {@code olly.event-log.type=kafka}
 * and publishes merged snapshots into {@link TallyView} and {@link PubSub}. Reserves sequence
 * {@code 1} for zero-count snapshots published on interaction open so Streams updates ({@code seq
 * >= 2}) always supersede them.
 */
@ConditionalOnRole(Role.CORE)
@ConditionalOnProperty(name = "olly.event-log.type", havingValue = "kafka")
@Component
class KafkaStreamsTallyRunner implements SmartLifecycle {
  private static final Logger logger = LoggerFactory.getLogger(KafkaStreamsTallyRunner.class);

  private final String bootstrapServers;
  private final String votesTopic;
  private final String applicationId;
  private final short replicationFactor;
  private final KafkaTopics topics;
  private final Recipes recipes;
  private final TallyView view;
  private final PubSub pubSub;
  private final JsonMapper json;
  private final Counter published;
  private final Map<UUID, Set<String>> offeredChoices = new ConcurrentHashMap<>();

  private volatile KafkaStreams streams;
  private volatile Path stateDir;

  @Autowired
  KafkaStreamsTallyRunner(
      OllyProperties olly,
      KafkaTopics topics,
      Recipes recipes,
      TallyView view,
      PubSub pubSub,
      JsonMapper json,
      MeterRegistry meters) {
    this(olly.eventLog().kafka(), topics, recipes, view, pubSub, json, meters);
  }

  KafkaStreamsTallyRunner(
      KafkaSettings kafka,
      KafkaTopics topics,
      Recipes recipes,
      TallyView view,
      PubSub pubSub,
      JsonMapper json,
      MeterRegistry meters) {
    this(
        kafka.bootstrapServers(),
        kafka.votesTopic(),
        kafka.consumerGroup() + "-vote-streams",
        kafka.replicationFactor(),
        topics,
        recipes,
        view,
        pubSub,
        json,
        meters);
  }

  KafkaStreamsTallyRunner(
      String bootstrapServers,
      String votesTopic,
      String applicationId,
      short replicationFactor,
      KafkaTopics topics,
      Recipes recipes,
      TallyView view,
      PubSub pubSub,
      JsonMapper json,
      MeterRegistry meters) {
    this.bootstrapServers = bootstrapServers;
    this.votesTopic = votesTopic;
    this.applicationId = applicationId;
    this.replicationFactor = replicationFactor;
    this.topics = topics;
    this.recipes = recipes;
    this.view = view;
    this.pubSub = pubSub;
    this.json = json;
    this.published =
        Counter.builder("olly.tally.snapshots")
            .description("Tally snapshots published")
            .register(meters);
  }

  @ApplicationModuleListener
  void on(InteractionOpened event) {
    if (recipes.find(event.kind()).isEmpty()) {
      return;
    }
    Set<String> choices = Set.copyOf(event.choices());
    offeredChoices.put(event.interactionId(), choices);
    if (view.latest(event.interactionId()).isPresent()) {
      return;
    }
    Map<String, Long> zeroCounts = new HashMap<>();
    choices.forEach(choice -> zeroCounts.put(choice, 0L));
    publish(new TallySnapshot(event.interactionId(), 1L, zeroCounts));
  }

  @ApplicationModuleListener
  void on(InteractionResultFinalized event) {
    offeredChoices.remove(event.interactionId());
  }

  @Override
  public synchronized void start() {
    if (streams != null) {
      return;
    }
    topics.ensure(votesTopic);
    Path dir = createStateDir();
    this.stateDir = dir;

    Properties props = new Properties();
    props.put(StreamsConfig.APPLICATION_ID_CONFIG, applicationId);
    props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
    props.put(StreamsConfig.REPLICATION_FACTOR_CONFIG, (int) replicationFactor);
    props.put(StreamsConfig.NUM_STREAM_THREADS_CONFIG, 1);
    props.put(StreamsConfig.STATESTORE_CACHE_MAX_BYTES_CONFIG, 0L);
    props.put(StreamsConfig.COMMIT_INTERVAL_MS_CONFIG, LiveTally.PUBLISH_INTERVAL_MS);
    props.put(StreamsConfig.STATE_DIR_CONFIG, dir.toString());
    props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");

    Topology topology = VoteStreamsTopology.build(votesTopic, json, this::publishFromStreams);
    KafkaStreams kafkaStreams = new KafkaStreams(topology, props);
    CountDownLatch runningLatch = new CountDownLatch(1);
    kafkaStreams.setStateListener((newState, _) -> {
      if (newState == KafkaStreams.State.RUNNING) {
        runningLatch.countDown();
      }
    });
    kafkaStreams.start();
    this.streams = kafkaStreams;

    try {
      if (!runningLatch.await(30, TimeUnit.SECONDS)) {
        logger.warn(
            "KafkaStreams tally runner '{}' did not reach RUNNING within 30s", applicationId);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public synchronized void stop() {
    KafkaStreams current = this.streams;
    this.streams = null;
    if (current != null) {
      current.close(Duration.ofSeconds(10));
    }
    Path dir = this.stateDir;
    this.stateDir = null;
    if (dir != null) {
      deleteDirectory(dir);
    }
  }

  @Override
  public boolean isRunning() {
    KafkaStreams current = this.streams;
    return current != null && current.state().isRunningOrRebalancing();
  }

  private void publishFromStreams(TallySnapshot snapshot) {
    Set<String> offered = offeredChoices.getOrDefault(snapshot.interactionId(), Set.of());
    Map<String, Long> merged = new HashMap<>();
    offered.forEach(choice -> merged.put(choice, 0L));
    merged.putAll(snapshot.counts());
    publish(new TallySnapshot(snapshot.interactionId(), snapshot.seq() + 1L, merged));
  }

  private void publish(TallySnapshot snapshot) {
    view.put(snapshot);
    pubSub.publish(
        TallySnapshot.channel(snapshot.interactionId()), json.writeValueAsBytes(snapshot));
    published.increment();
  }

  private static Path createStateDir() {
    try {
      return Files.createTempDirectory("olly-kstreams-");
    } catch (IOException e) {
      throw new IllegalStateException("Failed to create Kafka Streams state directory", e);
    }
  }

  private static void deleteDirectory(Path root) {
    try (Stream<Path> paths = Files.walk(root)) {
      paths
          .sorted(Comparator.reverseOrder())
          .forEach(path -> {
            try {
              Files.deleteIfExists(path);
            } catch (IOException ignored) {
              // Best-effort temp dir cleanup on shutdown.
            }
          });
    } catch (IOException ignored) {
      // Best-effort temp dir cleanup on shutdown.
    }
  }
}
