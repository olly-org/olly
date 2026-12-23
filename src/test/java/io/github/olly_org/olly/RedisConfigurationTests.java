package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.RedisClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class RedisConfigurationTests {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(Config.class, RedisConfiguration.class);

  @Test
  void skipsRedisClientWhenPubSubIsInMemory() {
    runner.run(context -> {
      assertThat(context).doesNotHaveBean(RedisClient.class);
      assertThat(context).doesNotHaveBean(RedisHealthIndicator.class);
    });
  }

  @Test
  void createsRedisClientWhenPubSubIsRedis() {
    runner
        .withPropertyValues(
            "olly.pubsub.type=redis", "olly.pubsub.redis.uri=redis://127.0.0.1:6379")
        .run(context -> {
          assertThat(context).hasSingleBean(RedisClient.class);
          assertThat(context).hasSingleBean(RedisHealthIndicator.class);
        });
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(OllyProperties.class)
  static class Config {}
}
