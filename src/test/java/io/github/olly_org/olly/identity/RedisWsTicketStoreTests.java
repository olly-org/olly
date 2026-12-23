package io.github.olly_org.olly.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.olly_org.olly.identity.AuthenticatedPrincipal.Anonymous;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ApiKeyPrincipal;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ExternalPrincipal;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ParticipantPrincipal;
import io.lettuce.core.RedisClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class RedisWsTicketStoreTests {
  @Container
  static final GenericContainer<?> VALKEY =
      new GenericContainer<>(DockerImageName.parse("valkey/valkey:8-alpine"))
          .withExposedPorts(6379);

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static RedisClient client;

  @BeforeAll
  static void startClient() {
    client = RedisClient.create("redis://" + VALKEY.getHost() + ":" + VALKEY.getMappedPort(6379));
  }

  @AfterAll
  static void stopClient() {
    if (client != null) {
      client.shutdown();
    }
  }

  @Test
  void redeemsTicketExactlyOnceAcrossSeparateInstancesUnderContention() throws Exception {
    String prefix = "ws-" + UUID.randomUUID().toString().substring(0, 8);
    UUID tenantId = UUID.randomUUID();
    UUID roomId = UUID.randomUUID();
    ApiKeyPrincipal principal = new ApiKeyPrincipal(tenantId, UUID.randomUUID(), "api-node");

    try (RedisWsTicketStore apiStore = new RedisWsTicketStore(client, prefix, JSON);
        RedisWsTicketStore gatewayStore = new RedisWsTicketStore(client, prefix, JSON);
        var pool = Executors.newVirtualThreadPerTaskExecutor()) {
      WsTicketService apiTickets =
          new WsTicketService(
              () -> tenantId,
              () -> Optional.of(principal),
              Clock.systemUTC(),
              Duration.ofSeconds(30),
              apiStore);
      WsTicketService gatewayTickets =
          new WsTicketService(
              () -> tenantId,
              Optional::empty,
              Clock.systemUTC(),
              Duration.ofSeconds(30),
              gatewayStore);

      IssuedWsTicket issued = apiTickets.issue(roomId, "host-secret");

      CountDownLatch start = new CountDownLatch(1);
      List<Future<Optional<VerifiedWsTicket>>> attempts = new ArrayList<>();
      for (int i = 0; i < 8; i++) {
        WsTicketService target = (i % 2 == 0) ? gatewayTickets : apiTickets;
        attempts.add(
            pool.submit(() -> {
              start.await();
              return target.consume(issued.ticket(), roomId);
            }));
      }
      start.countDown();

      List<VerifiedWsTicket> winners = new ArrayList<>();
      for (Future<Optional<VerifiedWsTicket>> attempt : attempts) {
        attempt.get().ifPresent(winners::add);
      }

      assertThat(winners)
          .containsExactly(new VerifiedWsTicket(tenantId, principal, roomId, "host-secret"));
    }
  }

  @ParameterizedTest
  @MethodSource("principals")
  void roundTripsEveryPrincipalKindThroughValkey(AuthenticatedPrincipal principal) {
    String prefix = "ws-" + UUID.randomUUID().toString().substring(0, 8);
    UUID roomId = UUID.randomUUID();

    try (RedisWsTicketStore apiStore = new RedisWsTicketStore(client, prefix, JSON);
        RedisWsTicketStore gatewayStore = new RedisWsTicketStore(client, prefix, JSON)) {
      WsTicketService apiTickets =
          new WsTicketService(
              principal::tenantId,
              () -> Optional.of(principal),
              Clock.systemUTC(),
              Duration.ofSeconds(30),
              apiStore);
      WsTicketService gatewayTickets =
          new WsTicketService(
              principal::tenantId,
              Optional::empty,
              Clock.systemUTC(),
              Duration.ofSeconds(30),
              gatewayStore);

      IssuedWsTicket issued = apiTickets.issue(roomId, null);

      assertThat(gatewayTickets.consume(issued.ticket(), roomId))
          .contains(new VerifiedWsTicket(principal.tenantId(), principal, roomId, null));
    }
  }

  @Test
  void expiresTicketsByValkeyTtlAndBurnsWrongRoomAttempts() {
    String prefix = "ws-" + UUID.randomUUID().toString().substring(0, 8);
    UUID tenantId = UUID.randomUUID();
    UUID roomId = UUID.randomUUID();
    Clock frozen = Clock.fixed(Instant.parse("2026-12-23T00:00:00Z"), ZoneOffset.UTC);

    try (RedisWsTicketStore store = new RedisWsTicketStore(client, prefix, JSON);
        var inspect = client.connect()) {
      WsTicketService shortLived =
          new WsTicketService(
              () -> tenantId, Optional::empty, frozen, Duration.ofMillis(150), store);
      IssuedWsTicket expiring = shortLived.issue(roomId, "tok");
      await()
          .atMost(Duration.ofSeconds(3))
          .untilAsserted(() -> assertThat(inspect.sync().keys(prefix + ":wst:*")).isEmpty());
      assertThat(shortLived.consume(expiring.ticket(), roomId)).isEmpty();

      WsTicketService normal =
          new WsTicketService(
              () -> tenantId, Optional::empty, Clock.systemUTC(), Duration.ofSeconds(30), store);
      IssuedWsTicket wrongRoom = normal.issue(roomId, "tok");
      assertThat(normal.consume(wrongRoom.ticket(), UUID.randomUUID())).isEmpty();
      assertThat(normal.consume(wrongRoom.ticket(), roomId)).isEmpty();
    }
  }

  private static Stream<AuthenticatedPrincipal> principals() {
    UUID tenant = UUID.randomUUID();
    return Stream.of(
        new Anonymous(tenant),
        new ApiKeyPrincipal(tenant, UUID.randomUUID(), "cli-key"),
        new ParticipantPrincipal(tenant, UUID.randomUUID()),
        new ExternalPrincipal(tenant, "sub-123", "https://idp.example.test"));
  }
}
