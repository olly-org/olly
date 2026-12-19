package io.github.olly_org.olly.room.routing;

import io.github.olly_org.olly.OllyProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RoomRouterConfiguration {
  @Bean
  RoomRouter roomRouter(OllyProperties properties) {
    return switch (properties.eventLog().type()) {
      case IN_MEMORY -> new LocalRoomRouter();
      case KAFKA ->
          throw new IllegalStateException("olly.event-log.type=kafka is not yet available.");
    };
  }
}
