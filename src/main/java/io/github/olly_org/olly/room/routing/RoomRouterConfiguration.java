package io.github.olly_org.olly.room.routing;

import io.github.olly_org.olly.KafkaTopics;
import io.github.olly_org.olly.OllyProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class RoomRouterConfiguration {
  @Bean
  RoomRouter roomRouter(OllyProperties properties, ObjectProvider<KafkaTopics> kafkaTopics) {
    return switch (properties.eventLog().type()) {
      case IN_MEMORY -> new LocalRoomRouter();
      case KAFKA -> new KafkaRoomRouter(properties.eventLog().kafka(), kafkaTopics.getObject());
    };
  }
}
