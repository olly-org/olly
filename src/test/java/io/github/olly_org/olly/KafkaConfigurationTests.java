package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class KafkaConfigurationTests {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(Config.class, KafkaConfiguration.class);

  @Test
  void skipsKafkaTopicsWhenEventLogIsInMemory() {
    runner.run(context -> {
      assertThat(context).doesNotHaveBean(KafkaTopics.class);
      assertThat(context).doesNotHaveBean(KafkaHealthIndicator.class);
    });
  }

  @Test
  void createsKafkaTopicsWhenEventLogIsKafka() {
    runner
        .withPropertyValues(
            "olly.event-log.type=kafka", "olly.event-log.kafka.bootstrap-servers=127.0.0.1:9092")
        .run(context -> {
          assertThat(context).hasSingleBean(KafkaTopics.class);
          assertThat(context).hasSingleBean(KafkaHealthIndicator.class);
        });
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(OllyProperties.class)
  static class Config {}
}
