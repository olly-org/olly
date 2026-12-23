package io.github.olly_org.olly.room.state;

import io.github.olly_org.olly.OllyProperties;
import io.lettuce.core.RedisClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class RoomStateStoreConfiguration {
  @Bean
  RoomStateStore roomStateStore(
      OllyProperties properties, ObjectProvider<RedisClient> redisClient, JsonMapper json) {
    return switch (properties.pubsub().type()) {
      case IN_MEMORY -> new InMemoryRoomStateStore();
      case REDIS ->
          new RedisRoomStateStore(
              redisClient.getObject(), properties.pubsub().redis().keyPrefix(), json);
    };
  }
}
