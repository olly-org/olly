package io.github.olly_org.olly;

import io.lettuce.core.RedisClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Provides a shared Lettuce {@link RedisClient} only when {@code olly.pubsub.type=redis}, so
 * standalone deployments start no Redis connections or I/O threads.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "olly.pubsub.type", havingValue = "redis")
class RedisConfiguration {
  @Bean(destroyMethod = "shutdown")
  RedisClient redisClient(OllyProperties olly) {
    return RedisClient.create(olly.pubsub().redis().uri());
  }

  @Bean
  RedisHealthIndicator redisHealthIndicator(RedisClient redisClient) {
    return new RedisHealthIndicator(redisClient);
  }
}
