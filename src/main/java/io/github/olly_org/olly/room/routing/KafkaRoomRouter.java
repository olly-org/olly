package io.github.olly_org.olly.room.routing;

import io.github.olly_org.olly.KafkaTopics;
import io.github.olly_org.olly.OllyProperties.EventLogSettings.KafkaSettings;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.CooperativeStickyAssignor;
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

/**
 * {@link RoomRouter} adapter backed by Apache Kafka. Keys commands by {@code roomId} so every
 * command for a room lands on the same partition, owned exclusively by one {@code core} instance in
 * the consumer group and processed serially in arrival order.
 */
final class KafkaRoomRouter implements RoomRouter, AutoCloseable {
  private static final Logger logger = LoggerFactory.getLogger(KafkaRoomRouter.class);

  private final String bootstrapServers;
  private final String topic;
  private final String consumerGroup;
  private final KafkaTopics topics;
  private final List<BiConsumer<UUID, byte[]>> handlers = new CopyOnWriteArrayList<>();
  private final Object producerLock = new Object();
  private final Object consumerLock = new Object();
  private final CountDownLatch assignedLatch = new CountDownLatch(1);
  private final AtomicBoolean closed = new AtomicBoolean(false);

  private volatile KafkaProducer<String, byte[]> producer;
  private volatile KafkaConsumer<String, byte[]> consumer;
  private volatile Thread consumerThread;

  KafkaRoomRouter(KafkaSettings settings, KafkaTopics topics) {
    this(
        settings.bootstrapServers(),
        settings.roomInputsTopic(),
        settings.consumerGroup() + "-rooms",
        topics);
  }

  KafkaRoomRouter(String bootstrapServers, String topic, String consumerGroup, KafkaTopics topics) {
    this.bootstrapServers = bootstrapServers;
    this.topic = topic;
    this.consumerGroup = consumerGroup;
    this.topics = topics;
  }

  @Override
  public void route(UUID roomId, byte[] command) {
    Objects.requireNonNull(roomId, "roomId");
    Objects.requireNonNull(command, "command");
    if (closed.get()) {
      throw new IllegalStateException("KafkaRoomRouter is closed.");
    }
    byte[] copy = command.clone();
    ProducerRecord<String, byte[]> record = new ProducerRecord<>(topic, roomId.toString(), copy);
    try {
      producer().send(record).get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while routing command for room " + roomId, e);
    } catch (ExecutionException e) {
      throw new IllegalStateException("Failed to route command for room " + roomId, e.getCause());
    }
  }

  @Override
  public Subscription subscribe(BiConsumer<UUID, byte[]> handler) {
    Objects.requireNonNull(handler, "handler");
    handlers.add(handler);
    ensureConsumerStarted();
    return () -> handlers.remove(handler);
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

  private void ensureConsumerStarted() {
    synchronized (consumerLock) {
      if (consumerThread == null && !closed.get()) {
        topics.ensure(topic);
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, consumerGroup);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(
            ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class.getName());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        props.put(
            ConsumerConfig.PARTITION_ASSIGNMENT_STRATEGY_CONFIG,
            CooperativeStickyAssignor.class.getName());
        KafkaConsumer<String, byte[]> kafkaConsumer = new KafkaConsumer<>(props);
        this.consumer = kafkaConsumer;
        this.consumerThread =
            Thread.ofVirtual()
                .name("kafka-room-router-" + topic)
                .start(() -> pollLoop(kafkaConsumer));
      }
    }
    try {
      if (!assignedLatch.await(15, TimeUnit.SECONDS)) {
        logger.debug("KafkaRoomRouter consumer on topic {} did not receive partitions yet", topic);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void pollLoop(KafkaConsumer<String, byte[]> kafkaConsumer) {
    try (kafkaConsumer) {
      kafkaConsumer.subscribe(
          List.of(topic),
          new ConsumerRebalanceListener() {
            @Override
            public void onPartitionsRevoked(Collection<TopicPartition> partitions) {}

            @Override
            public void onPartitionsAssigned(Collection<TopicPartition> partitions) {
              if (!partitions.isEmpty()) {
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
          UUID roomId = UUID.fromString(record.key());
          byte[] payload = record.value();
          for (BiConsumer<UUID, byte[]> handler : handlers) {
            try {
              handler.accept(roomId, payload.clone());
            } catch (RuntimeException e) {
              logger.warn("Room router handler failed for room {}", roomId, e);
            }
          }
        }
        try {
          kafkaConsumer.commitSync();
        } catch (WakeupException e) {
          throw e;
        } catch (RuntimeException e) {
          logger.warn("Failed to commit offsets on topic {}; will retry on next poll", topic, e);
        }
      }
    } catch (WakeupException ignored) {
      if (!closed.get()) {
        logger.warn("KafkaRoomRouter consumer woke up unexpectedly on topic {}", topic);
      }
    } finally {
      assignedLatch.countDown();
    }
  }

  @Override
  public void close() {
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
}
