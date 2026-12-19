package io.github.olly_org.olly.room.state;

import io.github.olly_org.olly.OllyProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RoomStateStoreConfiguration {
  @Bean
  RoomStateStore roomStateStore(OllyProperties properties) {
    return switch (properties.pubsub().type()) {
      case IN_MEMORY -> new InMemoryRoomStateStore();
      case REDIS -> throw new IllegalStateException("olly.pubsub.type=redis is not yet available.");
    };
  }
}
