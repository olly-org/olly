package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.OllyProperties.EventLogSettings;
import io.github.olly_org.olly.OllyProperties.Mode;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.OllyProperties.PubSubSettings;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.annotation.Configuration;

class OllyPropertiesTests {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(Config.class);

  @Test
  void defaultsToStandaloneWithEveryRoleInMemory() {
    runner.run(context -> {
      OllyProperties properties = context.getBean(OllyProperties.class);
      assertThat(properties.mode()).isEqualTo(Mode.STANDALONE);
      assertThat(properties.node().roles())
          .containsExactlyInAnyOrder(Role.API, Role.CORE, Role.GATEWAY);
      assertThat(properties.node().runsAllRoles()).isTrue();
      assertThat(properties.pubsub().type()).isEqualTo(PubSubSettings.Type.IN_MEMORY);
      assertThat(properties.pubsub().redis().uri()).isEqualTo("redis://localhost:6379");
      assertThat(properties.pubsub().redis().keyPrefix()).isEqualTo("olly");
      assertThat(properties.eventLog().type()).isEqualTo(EventLogSettings.Type.IN_MEMORY);
      assertThat(properties.eventLog().kafka().bootstrapServers()).isEqualTo("localhost:9092");
      assertThat(properties.eventLog().kafka().topicPrefix()).isEqualTo("olly");
      assertThat(properties.eventLog().kafka().consumerGroup()).isEqualTo("olly-core");
      assertThat(properties.eventLog().kafka().partitions()).isEqualTo(6);
      assertThat(properties.eventLog().kafka().replicationFactor()).isEqualTo((short) 1);
      assertThat(properties.voting().closeGrace()).isEqualTo(Duration.ofSeconds(2));
      assertThat(properties.auth().anonymous().enabled()).isTrue();
      assertThat(properties.auth().apiKey().enabled()).isTrue();
      assertThat(properties.auth().participantJwt().enabled()).isTrue();
      assertThat(properties.auth().participantJwt().ttl()).isEqualTo(Duration.ofHours(2));
      assertThat(properties.auth().externalJwt().enabled()).isFalse();
      assertThat(properties.auth().externalJwt().tenantClaim()).isEqualTo("tenant_id");
      assertThat(properties.auth().wsTicket().ttl()).isEqualTo(Duration.ofSeconds(30));
      assertThat(properties.auth().allowedOrigins()).isEmpty();
      assertThat(properties.ui().enabled()).isTrue();
      assertThat(properties.integration().allowPrivateWebhookUrls()).isFalse();
      assertThat(properties.integration().retryBaseDelay()).isEqualTo(Duration.ofSeconds(1));
      assertThat(properties.integration().maxDeliveryAttempts()).isEqualTo(5);
      assertThat(properties.integration().circuitFailureThreshold()).isEqualTo(5);
      assertThat(properties.integration().circuitCooldown()).isEqualTo(Duration.ofMinutes(5));
    });
  }

  @Test
  void rejectsInvalidAuthSettings() {
    runner
        .withPropertyValues("olly.auth.participant-jwt.ttl=0s")
        .run(context -> assertFailsMentioning(context, "olly.auth.participant-jwt.ttl"));
    runner
        .withPropertyValues("olly.auth.ws-ticket.ttl=-5s")
        .run(context -> assertFailsMentioning(context, "olly.auth.ws-ticket.ttl"));
    runner
        .withPropertyValues("olly.auth.participant-jwt.secret=too-short")
        .run(context -> assertFailsMentioning(context, "olly.auth.participant-jwt.secret"));
    runner
        .withPropertyValues("olly.auth.external-jwt.enabled=true")
        .run(context -> assertFailsMentioning(context, "olly.auth.external-jwt.issuer"));
    runner
        .withPropertyValues(
            "olly.auth.external-jwt.enabled=true",
            "olly.auth.external-jwt.issuer=https://idp.example.test",
            "olly.auth.external-jwt.hmac-secret=short")
        .run(context -> assertFailsMentioning(context, "olly.auth.external-jwt.hmac-secret"));
    runner
        .withPropertyValues("olly.integration.retry-base-delay=0s")
        .run(context -> assertFailsMentioning(context, "olly.integration.retry-base-delay"));
    runner
        .withPropertyValues("olly.integration.max-delivery-attempts=0")
        .run(context -> assertFailsMentioning(context, "olly.integration.max-delivery-attempts"));
    runner
        .withPropertyValues("olly.pubsub.redis.uri=")
        .run(context -> assertFailsMentioning(context, "olly.pubsub.redis.uri"));
    runner
        .withPropertyValues("olly.pubsub.redis.key-prefix= ")
        .run(context -> assertFailsMentioning(context, "olly.pubsub.redis.key-prefix"));
    runner
        .withPropertyValues("olly.event-log.kafka.bootstrap-servers=")
        .run(context -> assertFailsMentioning(context, "olly.event-log.kafka.bootstrap-servers"));
    runner
        .withPropertyValues("olly.event-log.kafka.topic-prefix= ")
        .run(context -> assertFailsMentioning(context, "olly.event-log.kafka.topic-prefix"));
    runner
        .withPropertyValues("olly.event-log.kafka.consumer-group= ")
        .run(context -> assertFailsMentioning(context, "olly.event-log.kafka.consumer-group"));
    runner
        .withPropertyValues("olly.event-log.kafka.partitions=0")
        .run(context -> assertFailsMentioning(context, "olly.event-log.kafka.partitions"));
    runner
        .withPropertyValues("olly.event-log.kafka.replication-factor=0")
        .run(context -> assertFailsMentioning(context, "olly.event-log.kafka.replication-factor"));
  }

  @Test
  void bindsAuthSettings() {
    runner
        .withPropertyValues(
            "olly.auth.anonymous.enabled=false",
            "olly.auth.api-key.enabled=true",
            "olly.auth.participant-jwt.ttl=30m",
            "olly.auth.participant-jwt.secret=0123456789abcdef0123456789abcdef",
            "olly.auth.external-jwt.enabled=true",
            "olly.auth.external-jwt.issuer=https://idp.example.test",
            "olly.auth.external-jwt.hmac-secret=fedcba9876543210fedcba9876543210",
            "olly.auth.external-jwt.tenant-claim=org_id",
            "olly.auth.ws-ticket.ttl=45s",
            "olly.auth.allowed-origins=https://a.example.test,https://b.example.test",
            "olly.ui.enabled=false")
        .run(context -> {
          OllyProperties properties = context.getBean(OllyProperties.class);
          assertThat(properties.auth().anonymous().enabled()).isFalse();
          assertThat(properties.auth().apiKey().enabled()).isTrue();
          assertThat(properties.auth().participantJwt().ttl()).isEqualTo(Duration.ofMinutes(30));
          assertThat(properties.auth().externalJwt().enabled()).isTrue();
          assertThat(properties.auth().externalJwt().issuer())
              .isEqualTo("https://idp.example.test");
          assertThat(properties.auth().externalJwt().tenantClaim()).isEqualTo("org_id");
          assertThat(properties.auth().wsTicket().ttl()).isEqualTo(Duration.ofSeconds(45));
          assertThat(properties.auth().allowedOrigins())
              .containsExactly("https://a.example.test", "https://b.example.test");
          assertThat(properties.ui().enabled()).isFalse();
        });
  }

  @Test
  void rejectsANegativeCloseGrace() {
    runner
        .withPropertyValues("olly.voting.close-grace=-1s")
        .run(context -> assertFailsMentioning(context, "olly.voting.close-grace"));
  }

  @Test
  void bindsKebabCaseValues() {
    runner
        .withPropertyValues("olly.pubsub.type=redis", "olly.event-log.type=in-memory")
        .run(context -> {
          OllyProperties properties = context.getBean(OllyProperties.class);
          assertThat(properties.pubsub().type()).isEqualTo(PubSubSettings.Type.REDIS);
          assertThat(properties.eventLog().type()).isEqualTo(EventLogSettings.Type.IN_MEMORY);
        });
  }

  @Test
  void standaloneRejectsSplitRoles() {
    runner
        .withPropertyValues("olly.node.roles=gateway")
        .run(context -> assertFailsMentioning(context, "olly.node.roles"));
  }

  @Test
  void clusterRejectsInMemoryPubSub() {
    runner
        .withPropertyValues("olly.mode=cluster")
        .run(context -> assertFailsMentioning(context, "olly.pubsub.type"));
  }

  @Test
  void clusterRejectsInMemoryEventLog() {
    runner
        .withPropertyValues("olly.mode=cluster", "olly.pubsub.type=redis")
        .run(context -> assertFailsMentioning(context, "olly.event-log.type"));
  }

  @Test
  void clusterAcceptsSplitRolesWithExternalBackends() {
    runner
        .withPropertyValues(
            "olly.mode=cluster",
            "olly.node.roles=gateway",
            "olly.pubsub.type=redis",
            "olly.event-log.type=kafka")
        .run(context -> {
          OllyProperties properties = context.getBean(OllyProperties.class);
          assertThat(properties.mode()).isEqualTo(Mode.CLUSTER);
          assertThat(properties.node().roles()).containsExactly(Role.GATEWAY);
          assertThat(properties.node().runsAllRoles()).isFalse();
        });
  }

  @Test
  void rejectsEmptyRoles() {
    runner
        .withPropertyValues("olly.node.roles=")
        .run(context -> assertFailsMentioning(context, "olly.node.roles"));
  }

  @Test
  void rejectsUnknownValues() {
    runner
        .withPropertyValues("olly.pubsub.type=nope")
        .run(context -> assertThat(context).hasFailed());
  }

  @Test
  void bindsFromEnvironmentVariables() {
    runner
        .withInitializer(context ->
            TestPropertyValues.of(
                    "OLLY_MODE=cluster",
                    "OLLY_NODE_ROLES=api,core",
                    "OLLY_PUBSUB_TYPE=redis",
                    "OLLY_EVENTLOG_TYPE=kafka")
                .applyTo(context.getEnvironment(), TestPropertyValues.Type.SYSTEM_ENVIRONMENT))
        .run(context -> {
          OllyProperties properties = context.getBean(OllyProperties.class);
          assertThat(properties.mode()).isEqualTo(Mode.CLUSTER);
          assertThat(properties.node().roles()).containsExactlyInAnyOrder(Role.API, Role.CORE);
          assertThat(properties.pubsub().type()).isEqualTo(PubSubSettings.Type.REDIS);
          assertThat(properties.eventLog().type()).isEqualTo(EventLogSettings.Type.KAFKA);
        });
  }

  private static void assertFailsMentioning(AssertableApplicationContext context, String property) {
    assertThat(context).hasFailed();
    assertThat(context.getStartupFailure()).rootCause().hasMessageContaining(property);
  }

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(OllyProperties.class)
  static class Config {}
}
