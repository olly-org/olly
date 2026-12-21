package io.github.olly_org.olly.identity;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ApiKeyPrincipal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WsTicketServiceTests {
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID ROOM = UUID.randomUUID();

  @Test
  void issuesAndConsumesSingleUseTicketBoundToTenantAndRoom() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-21T00:00:00Z"));
    ApiKeyPrincipal principal = new ApiKeyPrincipal(TENANT, UUID.randomUUID(), "backend");
    WsTicketService service =
        new WsTicketService(
            () -> TENANT, () -> Optional.of(principal), clock, Duration.ofSeconds(30));

    IssuedWsTicket issued = service.issue(ROOM, "host-secret");
    assertThat(issued.ticket()).startsWith(WsTicketService.TICKET_PREFIX);
    assertThat(issued.roomId()).isEqualTo(ROOM);
    assertThat(issued.expiresAt()).isEqualTo(Instant.parse("2026-12-21T00:00:30Z"));

    Optional<VerifiedWsTicket> first = service.consume(issued.ticket(), ROOM);
    assertThat(first)
        .isPresent()
        .get()
        .satisfies(verified -> {
          assertThat(verified.tenantId()).isEqualTo(TENANT);
          assertThat(verified.principal()).isEqualTo(principal);
          assertThat(verified.roomId()).isEqualTo(ROOM);
          assertThat(verified.roomToken()).isEqualTo("host-secret");
        });

    // Reusing the same ticket always fails.
    assertThat(service.consume(issued.ticket(), ROOM)).isEmpty();
  }

  @Test
  void rejectsExpiredTicketAndWrongRoom() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-21T00:00:00Z"));
    WsTicketService service =
        new WsTicketService(() -> TENANT, Optional::empty, clock, Duration.ofSeconds(30));

    IssuedWsTicket expiring = service.issue(ROOM, null);
    clock.advance(Duration.ofSeconds(30));
    assertThat(service.consume(expiring.ticket(), ROOM)).isEmpty();

    IssuedWsTicket wrongRoomTicket = service.issue(ROOM, "tok");
    assertThat(service.consume(wrongRoomTicket.ticket(), UUID.randomUUID())).isEmpty();
    // Wrong-room attempt also burned the single-use ticket.
    assertThat(service.consume(wrongRoomTicket.ticket(), ROOM)).isEmpty();
  }

  private static final class MutableClock extends Clock {
    private Instant now;

    MutableClock(Instant initial) {
      this.now = initial;
    }

    void advance(Duration duration) {
      this.now = this.now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
