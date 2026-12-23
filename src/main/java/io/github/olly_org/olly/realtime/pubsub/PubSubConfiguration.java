package io.github.olly_org.olly.realtime.pubsub;

import io.github.olly_org.olly.OllyProperties;
import io.lettuce.core.RedisClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class PubSubConfiguration {

  @Bean
  PubSub pubSub(OllyProperties ollyProperties, ObjectProvider<RedisClient> redisClient) {
    return switch (ollyProperties.pubsub().type()) {
      case IN_MEMORY -> new InMemoryPubSub();
      case REDIS ->
          new RedisPubSub(redisClient.getObject(), ollyProperties.pubsub().redis().keyPrefix());
    };
  }
}
