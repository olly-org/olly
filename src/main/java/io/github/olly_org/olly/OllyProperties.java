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
    @DefaultValue RoomSettings room) {

  public OllyProperties {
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
   */
  public record PubSubSettings(@DefaultValue("in-memory") Type type) {
    public enum Type {
      IN_MEMORY,
      REDIS
    }
  }

  /**
   * Durable, ordered stream of client input consumed by core.
   *
   * @param type Event log implementation. In-memory reaches only this instance and is lost on
   *     restart; use kafka when running multiple instances.
   */
  public record EventLogSettings(@DefaultValue("in-memory") Type type) {
    public enum Type {
      IN_MEMORY,
      KAFKA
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
}
