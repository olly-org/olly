package io.github.olly_org.olly.voting.ingest;

import io.github.olly_org.olly.KafkaTopics;
import io.github.olly_org.olly.OllyProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
class VoteLogConfiguration {
  @Bean
  VoteLog voteLog(
      OllyProperties properties, ObjectProvider<KafkaTopics> kafkaTopics, JsonMapper json) {
    return switch (properties.eventLog().type()) {
      case IN_MEMORY -> new InMemoryVoteLog();
      case KAFKA -> new KafkaVoteLog(properties.eventLog().kafka(), kafkaTopics.getObject(), json);
    };
  }
}
