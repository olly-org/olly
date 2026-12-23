package io.github.olly_org.olly;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides shared Kafka topic setup only when {@code olly.event-log.type=kafka}, so standalone
 * deployments start no Kafka clients or admin threads.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "olly.event-log.type", havingValue = "kafka")
class KafkaConfiguration {
  @Bean
  KafkaTopics kafkaTopics(OllyProperties olly) {
    return new KafkaTopics(olly.eventLog().kafka());
  }

  @Bean
  KafkaHealthIndicator kafkaHealthIndicator(OllyProperties olly) {
    return new KafkaHealthIndicator(olly.eventLog().kafka().bootstrapServers());
  }
}
