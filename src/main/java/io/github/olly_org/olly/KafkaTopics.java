package io.github.olly_org.olly;

import io.github.olly_org.olly.OllyProperties.EventLogSettings.KafkaSettings;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.errors.TopicExistsException;

/**
 * Lazily ensures Olly Kafka topics exist with the configured partition count and replication factor
 * before producers or consumers connect.
 */
public final class KafkaTopics {
  private final String bootstrapServers;
  private final int partitions;
  private final short replicationFactor;
  private final Set<String> ensured = ConcurrentHashMap.newKeySet();

  public KafkaTopics(KafkaSettings settings) {
    this(settings.bootstrapServers(), settings.partitions(), settings.replicationFactor());
  }

  public KafkaTopics(String bootstrapServers, int partitions, short replicationFactor) {
    this.bootstrapServers = bootstrapServers;
    this.partitions = partitions;
    this.replicationFactor = replicationFactor;
  }

  public void ensure(String topicName) {
    if (ensured.contains(topicName)) {
      return;
    }
    ensure(bootstrapServers, topicName, partitions, replicationFactor);
    ensured.add(topicName);
  }

  public static void ensure(
      String bootstrapServers, String topicName, int partitions, short replicationFactor) {
    Map<String, Object> config =
        Map.of(
            AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
            AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 15_000,
            AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 30_000);
    try (AdminClient admin = AdminClient.create(config)) {
      admin
          .createTopics(List.of(new NewTopic(topicName, partitions, replicationFactor)))
          .all()
          .get(30, TimeUnit.SECONDS);
    } catch (ExecutionException e) {
      if (e.getCause() instanceof TopicExistsException) {
        return;
      }
      throw new IllegalStateException("Failed to create Kafka topic '" + topicName + "'", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(
          "Interrupted while creating Kafka topic '" + topicName + "'", e);
    } catch (TimeoutException e) {
      throw new IllegalStateException("Timed out creating Kafka topic '" + topicName + "'", e);
    }
  }
}
