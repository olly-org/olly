package io.github.olly_org.olly.session;

import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.KafkaTopics;
import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.OllyProperties.EventLogSettings.KafkaSettings;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Synchronizes {@link InteractionOpened} and {@link InteractionClosed} domain events across cluster
 * nodes via Kafka {@code <prefix>.interaction-events}. Each instance subscribes with a unique
 * per-node consumer group, ignores events carrying its own {@code originNodeId}, and re-publishes
 * remote events inside a transaction so local {@code @ApplicationModuleListener} beans fire
 * normally without re-broadcasting loops.
 */
@Component
@ConditionalOnProperty(name = "olly.event-log.type", havingValue = "kafka")
class InteractionLifecycleBridge implements SmartLifecycle, AutoCloseable {
  private static final Logger logger = LoggerFactory.getLogger(InteractionLifecycleBridge.class);

  private final String bootstrapServers;
  private final String topic;
  private final String consumerGroup;
  private final String nodeId;
  private final KafkaTopics topics;
  private final ApplicationEventPublisher events;
  private final TransactionOperations transactions;
  private final JsonMapper json;
  private final Set<String> replayedKeys = ConcurrentHashMap.newKeySet();
  private final Object producerLock = new Object();
  private final AtomicBoolean closed = new AtomicBoolean(false);

  private volatile KafkaProducer<String, byte[]> producer;
  private volatile KafkaConsumer<String, byte[]> consumer;
  private volatile Thread consumerThread;

  @Autowired
  InteractionLifecycleBridge(
      OllyProperties olly,
      KafkaTopics topics,
      ApplicationEventPublisher events,
      TransactionTemplate transactions,
      JsonMapper json) {
    this(olly.eventLog().kafka(), Ids.newId().toString(), topics, events, transactions, json);
  }

  InteractionLifecycleBridge(
      KafkaSettings kafka,
      String nodeId,
      KafkaTopics topics,
      ApplicationEventPublisher events,
      TransactionOperations transactions,
      JsonMapper json) {
    this(
        kafka.bootstrapServers(),
        kafka.interactionEventsTopic(),
        kafka.consumerGroup() + "-lifecycle-" + nodeId,
        nodeId,
        topics,
        events,
        transactions,
        json);
  }

  InteractionLifecycleBridge(
      String bootstrapServers,
      String topic,
      String consumerGroup,
      String nodeId,
      KafkaTopics topics,
      ApplicationEventPublisher events,
      TransactionOperations transactions,
      JsonMapper json) {
    this.bootstrapServers = bootstrapServers;
    this.topic = topic;
    this.consumerGroup = consumerGroup;
    this.nodeId = nodeId;
    this.topics = topics;
    this.events = events;
    this.transactions = transactions;
    this.json = json;
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  void on(InteractionOpened event) {
    String key = replayKey(EventType.OPENED, event.interactionId());
    if (replayedKeys.remove(key)) {
      return;
    }
    publish(event.interactionId(), LifecycleEnvelope.opened(nodeId, event));
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
  void on(InteractionClosed event) {
    String key = replayKey(EventType.CLOSED, event.interactionId());
    if (replayedKeys.remove(key)) {
      return;
    }
    publish(event.interactionId(), LifecycleEnvelope.closed(nodeId, event));
  }

  @Override
  public synchronized void start() {
    if (consumerThread != null || closed.get()) {
      return;
    }
    topics.ensure(topic);
    CountDownLatch assignedLatch = new CountDownLatch(1);
    Properties props = new Properties();
    props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
    props.put(ConsumerConfig.GROUP_ID_CONFIG, consumerGroup);
    props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
    props.put(
        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class.getName());
    props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "latest");
    props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);

    KafkaConsumer<String, byte[]> kafkaConsumer = new KafkaConsumer<>(props);
    this.consumer = kafkaConsumer;
    this.consumerThread =
        Thread.ofVirtual()
            .name("kafka-interaction-lifecycle-" + nodeId)
            .start(() -> pollLoop(kafkaConsumer, assignedLatch));
    try {
      if (!assignedLatch.await(15, TimeUnit.SECONDS)) {
        logger.warn(
            "InteractionLifecycleBridge did not receive partitions on '{}' within 15s", topic);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  public synchronized void stop() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    KafkaConsumer<String, byte[]> currentConsumer = this.consumer;
    if (currentConsumer != null) {
      currentConsumer.wakeup();
    }
    Thread thread = this.consumerThread;
    if (thread != null) {
      try {
        thread.join(5_000);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    }
    KafkaProducer<String, byte[]> currentProducer = this.producer;
    if (currentProducer != null) {
      currentProducer.close(Duration.ofSeconds(5));
    }
  }

  @Override
  public boolean isRunning() {
    return consumerThread != null && !closed.get();
  }

  @Override
  public void close() {
    stop();
  }

  private void publish(UUID interactionId, LifecycleEnvelope envelope) {
    if (closed.get()) {
      return;
    }
    byte[] payload = json.writeValueAsBytes(envelope);
    try {
      producer().send(new ProducerRecord<>(topic, interactionId.toString(), payload)).get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      logger.warn("Interrupted publishing lifecycle event for interaction {}", interactionId, e);
    } catch (ExecutionException e) {
      logger.warn(
          "Failed to publish lifecycle event for interaction {}", interactionId, e.getCause());
    }
  }

  private KafkaProducer<String, byte[]> producer() {
    KafkaProducer<String, byte[]> current = this.producer;
    if (current != null) {
      return current;
    }
    synchronized (producerLock) {
      if (this.producer == null) {
        topics.ensure(topic);
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(
            ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ByteArraySerializer.class.getName());
        props.put(ProducerConfig.ACKS_CONFIG, "all");
        props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
        props.put(ProducerConfig.LINGER_MS_CONFIG, 0);
        props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 30_000);
        this.producer = new KafkaProducer<>(props);
      }
      return this.producer;
    }
  }

  private void pollLoop(KafkaConsumer<String, byte[]> kafkaConsumer, CountDownLatch assignedLatch) {
    try (kafkaConsumer) {
      kafkaConsumer.subscribe(
          List.of(topic),
          new ConsumerRebalanceListener() {
            @Override
            public void onPartitionsRevoked(Collection<TopicPartition> partitions) {}

            @Override
            public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
              if (!partitions.isEmpty()) {
                kafkaConsumer.seekToEnd(partitions);
                partitions.forEach(kafkaConsumer::position);
                assignedLatch.countDown();
              }
            }
          });
      while (!closed.get()) {
        ConsumerRecords<String, byte[]> records = kafkaConsumer.poll(Duration.ofMillis(100));
        if (records.isEmpty()) {
          continue;
        }
        for (ConsumerRecord<String, byte[]> record : records) {
          handleEnvelope(json.readValue(record.value(), LifecycleEnvelope.class));
        }
        try {
          kafkaConsumer.commitSync();
        } catch (WakeupException e) {
          throw e;
        } catch (RuntimeException e) {
          logger.warn("Failed to commit lifecycle offsets on '{}'; will retry next poll", topic, e);
        }
      }
    } catch (WakeupException ignored) {
      if (!closed.get()) {
        logger.warn("InteractionLifecycleBridge woke up unexpectedly on '{}'", topic);
      }
    } finally {
      assignedLatch.countDown();
    }
  }

  private void handleEnvelope(LifecycleEnvelope envelope) {
    if (nodeId.equals(envelope.originNodeId())) {
      return;
    }
    String key = replayKey(envelope.type(), envelope.interactionId());
    replayedKeys.add(key);
    try {
      Object event = envelope.toEvent();
      transactions.executeWithoutResult(_ -> events.publishEvent(event));
    } catch (RuntimeException e) {
      replayedKeys.remove(key);
      logger.warn(
          "Failed to replay {} event for interaction {}",
          envelope.type(),
          envelope.interactionId(),
          e);
    }
  }

  private static String replayKey(EventType type, UUID interactionId) {
    return type.name() + ":" + interactionId;
  }

  private enum EventType {
    OPENED,
    CLOSED
  }

  private record LifecycleEnvelope(
      String originNodeId,
      EventType type,
      UUID interactionId,
      UUID sessionId,
      UUID tenantId,
      String kind,
      Set<String> choices,
      Instant timestamp,
      String correctChoice) {

    static LifecycleEnvelope opened(String originNodeId, InteractionOpened event) {
      return new LifecycleEnvelope(
          originNodeId,
          EventType.OPENED,
          event.interactionId(),
          event.sessionId(),
          event.tenantId(),
          event.kind().id(),
          event.choices(),
          event.openedAt(),
          event.correctChoice());
    }

    static LifecycleEnvelope closed(String originNodeId, InteractionClosed event) {
      return new LifecycleEnvelope(
          originNodeId,
          EventType.CLOSED,
          event.interactionId(),
          null,
          event.tenantId(),
          null,
          null,
          event.closedAt(),
          null);
    }

    Object toEvent() {
      return switch (type) {
        case OPENED ->
            new InteractionOpened(
                interactionId,
                sessionId,
                tenantId,
                new InteractionKind(kind),
                choices == null ? Set.of() : choices,
                timestamp,
                correctChoice);
        case CLOSED -> new InteractionClosed(interactionId, tenantId, timestamp);
      };
    }
  }
}
