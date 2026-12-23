package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.OllyProperties;
import io.lettuce.core.RedisClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class TallyViewConfiguration {
  @Bean
  TallyView tallyView(
      OllyProperties ollyProperties, ObjectProvider<RedisClient> redisClient, JsonMapper json) {
    return switch (ollyProperties.pubsub().type()) {
      case IN_MEMORY -> new InMemoryTallyView();
      case REDIS ->
          new RedisTallyView(
              redisClient.getObject(), ollyProperties.pubsub().redis().keyPrefix(), json);
    };
  }
}
