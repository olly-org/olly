package io.github.olly_org.olly.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.room.routing.RoomRouter;
import io.github.olly_org.olly.room.routing.TestRoomRouter;
import io.github.olly_org.olly.room.state.RoomSnapshot;
import io.github.olly_org.olly.room.state.RoomStateStore;
import io.github.olly_org.olly.room.state.TestRoomStateStore;
import io.github.olly_org.olly.session.Session;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.session.SessionService;
import io.github.olly_org.olly.voting.leaderboard.LeaderboardEntry;
import io.github.olly_org.olly.voting.leaderboard.LeaderboardService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
class RoomEngineTests {
  private static final Instant T0 = Instant.parse("2026-12-19T12:00:00Z");

  @Autowired SessionService sessions;

  @Autowired LeaderboardService leaderboard;

  @Autowired JsonMapper json;

  private MutableClock clock;
  private RoomRouter router;
  private RoomStateStore stateStore;
  private List<RoomUpdate> published;
  private AtomicReference<UUID> activeTenant;
  private RoomEngine engine;
  private RoomService rooms;

  @BeforeEach
  void setUp() {
    clock = new MutableClock(T0);
    router = TestRoomRouter.local();
    stateStore = TestRoomStateStore.inMemory();
    published = new CopyOnWriteArrayList<>();
    activeTenant = new AtomicReference<>(TenantContext.DEFAULT_TENANT_ID);
    RoomGames games = new RoomGames(List.of(new TestCounterRoomGame(SessionKind.PROMPT)));
    RoomCommandTracker tracker = new RoomCommandTracker();
    PubSub pubSub =
        new PubSub() {
          @Override
          public void publish(String channel, byte[] payload) {
            published.add(json.readValue(payload, RoomUpdate.class));
          }

          @Override
          public Subscription subscribe(String channel, Consumer<byte[]> listener) {
            throw new UnsupportedOperationException();
          }
        };
    engine =
        new RoomEngine(
            router,
            stateStore,
            games,
            leaderboard,
            pubSub,
            tracker,
            json,
            clock,
            new SimpleMeterRegistry());
    engine.start();
    rooms =
        new RoomService(
            sessions, games, router, stateStore, tracker, activeTenant::get, json, clock);
  }

  @AfterEach
  void tearDown() {
    engine.stop();
  }

  @Test
  void isolatesPerViewerViewsHashesTokensAndResumesSeats() {
    Session session = sessions.create(SessionKind.PROMPT);
    OpenedRoom opened = rooms.openForSession(session.getId());

    JoinedRoom alice = rooms.joinByCode(session.getJoinCode(), "Alice");
    JoinedRoom bob = rooms.joinByCode(session.getJoinCode(), "Bob");

    assertThat(alice.view().get("yourSecret").stringValue()).isEqualTo("secret-Alice");
    assertThat(bob.view().get("yourSecret").stringValue()).isEqualTo("secret-Bob");
    assertThat(opened.view().has("yourSecret")).isFalse();

    // Snapshot bytes never store plaintext host or resume tokens.
    RoomSnapshot snapshot = stateStore.find(opened.roomId()).orElseThrow();
    String serialized = new String(snapshot.state(), StandardCharsets.UTF_8);
    assertThat(serialized)
        .doesNotContain(opened.hostToken())
        .doesNotContain(alice.resumeToken())
        .doesNotContain(bob.resumeToken());

    // Resuming returns the existing participant without adding a new seat.
    ResumedRoom resumed = rooms.resume(opened.roomId(), alice.resumeToken());
    assertThat(resumed.participantId()).isEqualTo(alice.participantId());
    assertThat(resumed.displayName()).isEqualTo("Alice");
    assertThat(resumed.view().get("yourSecret").stringValue()).isEqualTo("secret-Alice");
    assertThat(rooms.find(opened.roomId()).orElseThrow().participantCount()).isEqualTo(2);

    assertThatThrownBy(() -> rooms.resume(opened.roomId(), "wrong-token"))
        .isInstanceOf(InvalidRoomTokenException.class);
  }

  @Test
  void deduplicatesInputsAndAwardsPointsOnce() {
    Session session = sessions.create(SessionKind.PROMPT);
    OpenedRoom opened = rooms.openForSession(session.getId());
    JoinedRoom alice = rooms.joinByCode(session.getJoinCode(), "Alice");
    UUID inputId = UUID.randomUUID();

    RoomViewSnapshot first =
        rooms.submitInput(
            opened.roomId(),
            alice.resumeToken(),
            inputId,
            "score",
            json.readTree("{\"points\": 250}"));
    RoomViewSnapshot retry =
        rooms.submitInput(
            opened.roomId(),
            alice.resumeToken(),
            inputId,
            "score",
            json.readTree("{\"points\": 250}"));

    assertThat(retry.version()).isEqualTo(first.version());
    assertThat(leaderboard.top(session.getId()))
        .containsExactly(new LeaderboardEntry(alice.participantId(), 250L, 1));
  }

  @Test
  void resumesAbsoluteDeadlineTimersAfterFailoverToANewEngine() {
    Session session = sessions.create(SessionKind.PROMPT);
    OpenedRoom opened = rooms.openForSession(session.getId());

    RoomViewSnapshot timed =
        rooms.submitInput(
            opened.roomId(),
            opened.hostToken(),
            UUID.randomUUID(),
            "start_timer",
            json.readTree("{\"durationMillis\": 10000}"));
    assertThat(timed.nextDeadline()).isEqualTo(T0.plusSeconds(10));

    // Advance 5 seconds: deadline not yet due.
    clock.advanceSeconds(5);
    engine.tickDueRooms();
    assertThat(rooms.view(opened.roomId(), opened.hostToken()).view().get("phase").stringValue())
        .isEqualTo("TIMED");

    // Simulate failover: stop the old engine and boot a fresh engine sharing only RoomStateStore.
    engine.stop();
    RoomRouter freshRouter = TestRoomRouter.local();
    RoomGames games = new RoomGames(List.of(new TestCounterRoomGame(SessionKind.PROMPT)));
    RoomEngine replacement =
        new RoomEngine(
            freshRouter,
            stateStore,
            games,
            leaderboard,
            new PubSub() {
              @Override
              public void publish(String channel, byte[] payload) {
                published.add(json.readValue(payload, RoomUpdate.class));
              }

              @Override
              public Subscription subscribe(String channel, Consumer<byte[]> listener) {
                throw new UnsupportedOperationException();
              }
            },
            new RoomCommandTracker(),
            json,
            clock,
            new SimpleMeterRegistry());
    replacement.start();
    try {
      clock.advanceSeconds(5);
      replacement.tickDueRooms();

      RoomViewSnapshot afterTick = rooms.view(opened.roomId(), opened.hostToken());
      assertThat(afterTick.view().get("phase").stringValue()).isEqualTo("EXPIRED");
      assertThat(afterTick.view().get("ticks").asInt()).isEqualTo(1);
      assertThat(afterTick.nextDeadline()).isNull();
      assertThat(published.getLast().version()).isEqualTo(afterTick.version());
    } finally {
      replacement.stop();
    }
  }

  @Test
  void isolatesRoomsByTenant() {
    Session session = sessions.create(SessionKind.PROMPT);
    OpenedRoom opened = rooms.openForSession(session.getId());

    activeTenant.set(UUID.randomUUID());

    assertThat(rooms.find(opened.roomId())).isEmpty();
    assertThat(rooms.findBySessionId(session.getId())).isEmpty();
    assertThatThrownBy(() -> rooms.resume(opened.roomId(), opened.hostToken()))
        .isInstanceOf(RoomNotFoundException.class);
    assertThatThrownBy(() ->
            rooms.submitInput(
                opened.roomId(), opened.hostToken(), UUID.randomUUID(), "start_timer", null))
        .isInstanceOf(RoomNotFoundException.class);
  }

  private static final class MutableClock extends Clock {
    private Instant current;

    MutableClock(Instant initial) {
      this.current = initial;
    }

    void advanceSeconds(long seconds) {
      current = current.plusSeconds(seconds);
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
      return current;
    }
  }
}
