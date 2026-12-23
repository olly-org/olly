package io.github.olly_org.olly;

import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Olly deployment settings.
 *
 * @param mode How this deployment runs. Standalone runs every role in a single instance and allows
 *     in-memory pub/sub and event log. Cluster splits roles across instances and requires redis and
 *     kafka.
 */
@ConfigurationProperties("olly")
public record OllyProperties(
    @DefaultValue("standalone") Mode mode,
    @DefaultValue NodeSettings node,
    @DefaultValue PubSubSettings pubsub,
    @DefaultValue EventLogSettings eventLog,
    @DefaultValue VotingSettings voting,
    @DefaultValue RoomSettings room,
    @DefaultValue AuthSettings auth,
    @DefaultValue UiSettings ui,
    @DefaultValue IntegrationSettings integration) {

  public OllyProperties {
    auth = auth == null ? AuthSettings.defaults() : auth;
    ui = ui == null ? new UiSettings(true) : ui;
    integration = integration == null ? IntegrationSettings.defaults() : integration;
    switch (mode) {
      case STANDALONE -> {
        if (!node.runsAllRoles()) {
          throw new IllegalArgumentException(
              "olly.node.roles must include api, core and gateway when olly.mode=standalone."
                  + " "
                  + "Set olly.mode=cluster to split roles across instances.");
        }
      }
      case CLUSTER -> {
        if (pubsub.type() == PubSubSettings.Type.IN_MEMORY) {
          throw new IllegalArgumentException(
              "olly.pubsub.type=in-memory is not compatible with olly.mode=cluster. Use redis.");
        }
        if (eventLog.type() == EventLogSettings.Type.IN_MEMORY) {
          throw new IllegalArgumentException(
              "olly.event-log.type=in-memory is not compatible with olly.mode=cluster. Use kafka.");
        }
      }
    }
  }

  public enum Mode {
    STANDALONE,
    CLUSTER
  }

  /**
   * This instance's role in an Olly deployment.
   *
   * @param roles Comma-separated list of roles this instance runs.
   */
  public record NodeSettings(@DefaultValue({"api", "core", "gateway"}) Set<Role> roles) {
    public NodeSettings {
      if (roles.isEmpty()) {
        throw new IllegalArgumentException("olly.node.roles must not be empty.");
      }
      roles = Set.copyOf(roles);
    }

    public boolean runsAllRoles() {
      return roles.containsAll(EnumSet.allOf(Role.class));
    }

    public enum Role {
      API,
      CORE,
      GATEWAY
    }
  }

  /**
   * Fan-out of live updates from core to gateways.
   *
   * @param type Pub/sub implementation. In-memory reaches only this instance; use redis when
   *     running multiple instances.
   * @param redis Redis or Valkey connection settings used when {@code type=redis}.
   */
  public record PubSubSettings(
      @DefaultValue("in-memory") Type type, @DefaultValue RedisSettings redis) {
    public PubSubSettings {
      redis = redis == null ? RedisSettings.defaults() : redis;
    }

    public static PubSubSettings inMemory() {
      return new PubSubSettings(Type.IN_MEMORY, RedisSettings.defaults());
    }

    public enum Type {
      IN_MEMORY,
      REDIS
    }

    /**
     * Redis or Valkey connection settings.
     *
     * @param uri Connection URI, e.g. {@code redis://localhost:6379}.
     * @param keyPrefix Prefix prepended to Redis keys and sharded pub/sub channels.
     */
    public record RedisSettings(
        @DefaultValue("redis://localhost:6379") String uri,
        @DefaultValue("olly") String keyPrefix) {
      public RedisSettings {
        uri = uri == null ? "" : uri.strip();
        keyPrefix = keyPrefix == null ? "" : keyPrefix.strip();
        if (uri.isBlank()) {
          throw new IllegalArgumentException("olly.pubsub.redis.uri must not be blank.");
        }
        if (keyPrefix.isBlank()) {
          throw new IllegalArgumentException("olly.pubsub.redis.key-prefix must not be blank.");
        }
      }

      public static RedisSettings defaults() {
        return new RedisSettings("redis://localhost:6379", "olly");
      }
    }
  }

  /**
   * Durable, ordered stream of client input consumed by core.
   *
   * @param type Event log implementation. In-memory reaches only this instance and is lost on
   *     restart; use kafka when running multiple instances.
   * @param kafka Kafka broker and topic settings used when {@code type=kafka}.
   */
  public record EventLogSettings(
      @DefaultValue("in-memory") Type type, @DefaultValue KafkaSettings kafka) {
    public EventLogSettings {
      kafka = kafka == null ? KafkaSettings.defaults() : kafka;
    }

    public static EventLogSettings inMemory() {
      return new EventLogSettings(Type.IN_MEMORY, KafkaSettings.defaults());
    }

    public enum Type {
      IN_MEMORY,
      KAFKA
    }

    /**
     * Apache Kafka connection and topic settings.
     *
     * @param bootstrapServers Comma-separated {@code host:port} Kafka bootstrap servers.
     * @param topicPrefix Prefix prepended to Olly Kafka topic names.
     * @param consumerGroup Base consumer group prefix shared by {@code core} instances.
     * @param partitions Default partition count when creating missing Olly topics.
     * @param replicationFactor Replication factor when creating missing Olly topics.
     */
    public record KafkaSettings(
        @DefaultValue("localhost:9092") String bootstrapServers,
        @DefaultValue("olly") String topicPrefix,
        @DefaultValue("olly-core") String consumerGroup,
        @DefaultValue("6") int partitions,
        @DefaultValue("1") short replicationFactor) {
      public KafkaSettings {
        bootstrapServers = bootstrapServers == null ? "" : bootstrapServers.strip();
        topicPrefix = topicPrefix == null ? "" : topicPrefix.strip();
        consumerGroup = consumerGroup == null ? "" : consumerGroup.strip();
        if (bootstrapServers.isBlank()) {
          throw new IllegalArgumentException(
              "olly.event-log.kafka.bootstrap-servers must not be blank.");
        }
        if (topicPrefix.isBlank()) {
          throw new IllegalArgumentException(
              "olly.event-log.kafka.topic-prefix must not be blank.");
        }
        if (consumerGroup.isBlank()) {
          throw new IllegalArgumentException(
              "olly.event-log.kafka.consumer-group must not be blank.");
        }
        if (partitions < 1) {
          throw new IllegalArgumentException("olly.event-log.kafka.partitions must be at least 1.");
        }
        if (replicationFactor < 1) {
          throw new IllegalArgumentException(
              "olly.event-log.kafka.replication-factor must be at least 1.");
        }
      }

      public static KafkaSettings defaults() {
        return new KafkaSettings("localhost:9092", "olly", "olly-core", 6, (short) 1);
      }

      public String votesTopic() {
        return topicPrefix + ".votes";
      }

      public String roomInputsTopic() {
        return topicPrefix + ".room-inputs";
      }

      public String interactionEventsTopic() {
        return topicPrefix + ".interaction-events";
      }
    }
  }

  /**
   * How votes are counted.
   *
   * @param closeGrace How long after an interaction closes to wait for votes received before the
   *     close that are still on their way, before its result is made final.
   */
  public record VotingSettings(@DefaultValue("2s") Duration closeGrace) {
    public VotingSettings {
      if (closeGrace.isNegative()) {
        throw new IllegalArgumentException("olly.voting.close-grace must not be negative.");
      }
    }
  }

  /**
   * Room game settings.
   *
   * @param blockedWords Additional case-insensitive terms rejected by room text moderation.
   */
  public record RoomSettings(@DefaultValue({}) List<String> blockedWords) {
    public RoomSettings {
      blockedWords = blockedWords == null ? List.of() : List.copyOf(blockedWords);
    }
  }

  /**
   * Authentication and origin settings. Auth methods are independently switchable and can be
   * enabled side by side.
   *
   * @param anonymous Allow unauthenticated API access scoped to the built-in default tenant.
   * @param apiKey Allow tenant-scoped API keys via {@code Authorization: Bearer} or {@code
   *     X-Api-Key}.
   * @param participantJwt Allow short-lived signed participant JWTs minted by Olly.
   * @param externalJwt Allow externally signed HS256 JWTs carrying a tenant claim.
   * @param allowedOrigins Allowed CORS and WebSocket origins; empty disables cross-origin access.
   */
  public record AuthSettings(
      @DefaultValue AnonymousSettings anonymous,
      @DefaultValue ApiKeyAuthSettings apiKey,
      @DefaultValue ParticipantJwtSettings participantJwt,
      @DefaultValue ExternalJwtSettings externalJwt,
      @DefaultValue WsTicketSettings wsTicket,
      @DefaultValue({}) List<String> allowedOrigins) {

    public AuthSettings {
      anonymous = anonymous == null ? new AnonymousSettings(true) : anonymous;
      apiKey = apiKey == null ? new ApiKeyAuthSettings(true) : apiKey;
      participantJwt =
          participantJwt == null
              ? new ParticipantJwtSettings(true, "", Duration.ofHours(2))
              : participantJwt;
      externalJwt =
          externalJwt == null ? new ExternalJwtSettings(false, "", "", "tenant_id") : externalJwt;
      wsTicket = wsTicket == null ? new WsTicketSettings(Duration.ofSeconds(30)) : wsTicket;
      allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }

    public static AuthSettings defaults() {
      return new AuthSettings(null, null, null, null, null, List.of());
    }

    public record WsTicketSettings(@DefaultValue("PT30S") Duration ttl) {
      public WsTicketSettings {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
          throw new IllegalArgumentException("olly.auth.ws-ticket.ttl must be positive.");
        }
      }
    }

    public record AnonymousSettings(@DefaultValue("true") boolean enabled) {}

    public record ApiKeyAuthSettings(@DefaultValue("true") boolean enabled) {}

    public record ParticipantJwtSettings(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("") String secret,
        @DefaultValue("PT2H") Duration ttl) {
      public ParticipantJwtSettings {
        secret = secret == null ? "" : secret;
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
          throw new IllegalArgumentException("olly.auth.participant-jwt.ttl must be positive.");
        }
        if (enabled && !secret.isBlank() && secret.length() < 32) {
          throw new IllegalArgumentException(
              "olly.auth.participant-jwt.secret must be at least 32 characters.");
        }
      }
    }

    public record ExternalJwtSettings(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String issuer,
        @DefaultValue("") String hmacSecret,
        @DefaultValue("tenant_id") String tenantClaim) {
      public ExternalJwtSettings {
        issuer = issuer == null ? "" : issuer.strip();
        hmacSecret = hmacSecret == null ? "" : hmacSecret;
        tenantClaim = tenantClaim == null ? "" : tenantClaim.strip();
        if (enabled) {
          if (issuer.isBlank()) {
            throw new IllegalArgumentException(
                "olly.auth.external-jwt.issuer must be set when external JWT auth is enabled.");
          }
          if (hmacSecret.length() < 32) {
            throw new IllegalArgumentException(
                "olly.auth.external-jwt.hmac-secret must be at least 32 characters when"
                    + " external JWT auth is enabled.");
          }
          if (tenantClaim.isBlank()) {
            throw new IllegalArgumentException(
                "olly.auth.external-jwt.tenant-claim must not be blank.");
          }
        }
      }
    }
  }

  /**
   * Built-in browser UI settings.
   *
   * @param enabled Serve the built-in static host and participant pages. Set {@code false} for
   *     headless API-only deployments.
   */
  public record UiSettings(@DefaultValue("true") boolean enabled) {}

  /**
   * Outbound integration and webhook delivery settings.
   *
   * @param allowPrivateWebhookUrls Allow {@code http://} and private or loopback webhook URLs for
   *     local development and tests. Leave {@code false} in production.
   * @param retryBaseDelay Base delay before the first retry after a failed delivery attempt.
   * @param maxDeliveryAttempts Maximum delivery attempts before a delivery is marked failed.
   * @param circuitFailureThreshold Consecutive delivery failures before opening a webhook's circuit
   *     breaker.
   * @param circuitCooldown How long an open circuit breaker skips deliveries for a failing webhook.
   */
  public record IntegrationSettings(
      @DefaultValue("false") boolean allowPrivateWebhookUrls,
      @DefaultValue("PT1S") Duration retryBaseDelay,
      @DefaultValue("5") int maxDeliveryAttempts,
      @DefaultValue("5") int circuitFailureThreshold,
      @DefaultValue("PT5M") Duration circuitCooldown) {
    public IntegrationSettings {
      if (retryBaseDelay == null || retryBaseDelay.isNegative() || retryBaseDelay.isZero()) {
        throw new IllegalArgumentException("olly.integration.retry-base-delay must be positive.");
      }
      if (maxDeliveryAttempts < 1) {
        throw new IllegalArgumentException(
            "olly.integration.max-delivery-attempts must be at least 1.");
      }
      if (circuitFailureThreshold < 1) {
        throw new IllegalArgumentException(
            "olly.integration.circuit-failure-threshold must be at least 1.");
      }
      if (circuitCooldown == null || circuitCooldown.isNegative() || circuitCooldown.isZero()) {
        throw new IllegalArgumentException("olly.integration.circuit-cooldown must be positive.");
      }
    }

    public static IntegrationSettings defaults() {
      return new IntegrationSettings(false, Duration.ofSeconds(1), 5, 5, Duration.ofMinutes(5));
    }
  }
}
