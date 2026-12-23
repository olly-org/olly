package io.github.olly_org.olly;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

/** Reports Redis / Valkey reachability via {@code PING} when {@code olly.pubsub.type=redis}. */
final class RedisHealthIndicator implements HealthIndicator {
  private static final long TIMEOUT_SECONDS = 3;

  private final RedisClient client;

  RedisHealthIndicator(RedisClient client) {
    this.client = client;
  }

  @Override
  public Health health() {
    try (StatefulRedisConnection<String, String> connection = client.connect()) {
      String reply = connection.async().ping().get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
      if ("PONG".equalsIgnoreCase(reply)) {
        return Health.up().withDetail("ping", reply).build();
      }
      return Health.down().withDetail("ping", reply).build();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return Health.down(e).build();
    } catch (Exception e) {
      return Health.down(e).build();
    }
  }
}
