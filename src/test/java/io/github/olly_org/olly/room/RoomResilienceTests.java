package io.github.olly_org.olly.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.room.routing.RoomRouter;
import io.github.olly_org.olly.room.routing.TestRoomRouter;
import io.github.olly_org.olly.room.state.RoomStateStore;
import io.github.olly_org.olly.room.state.TestRoomStateStore;
import io.github.olly_org.olly.session.Session;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.session.SessionService;
import io.github.olly_org.olly.voting.leaderboard.LeaderboardEntry;
import io.github.olly_org.olly.voting.leaderboard.LeaderboardService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
class RoomResilienceTests {
  private static final Instant T0 = Instant.parse("2026-12-19T16:00:00Z");

  @Autowired SessionService sessions;

  @Autowired RoomGames games;

  @Autowired LeaderboardService leaderboard;

  @Autowired JsonMapper json;

  @RepeatedTest(3)
  void isolatesConcurrentPromptRoomsRecordsMetricsAndMatchesAuthorScores() throws Exception {
    Clock clock = Clock.fixed(T0, ZoneOffset.UTC);
    RoomRouter router = TestRoomRouter.local();
    RoomStateStore store = TestRoomStateStore.inMemory();
    RoomCommandTracker tracker = new RoomCommandTracker();
    SimpleMeterRegistry meters = new SimpleMeterRegistry();
    RoomEngine engine =
        new RoomEngine(
            router, store, games, leaderboard, noopPubSub(), tracker, json, clock, meters);
    engine.start();
    RoomService rooms =
        new RoomService(
            sessions,
            games,
            router,
            store,
            tracker,
            () -> TenantContext.DEFAULT_TENANT_ID,
            json,
            clock);

    int roomCount = 8;
    try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
      List<Callable<Void>> tasks = new ArrayList<>();
      for (int r = 0; r < roomCount; r++) {
        int roomIndex = r;
        tasks.add(() -> {
          Session session = sessions.create(SessionKind.PROMPT);
          OpenedRoom opened = rooms.openForSession(session.getId());
          List<JoinedRoom> players = new ArrayList<>();
          for (int p = 0; p < 4; p++) {
            players.add(rooms.joinByCode(session.getJoinCode(), "R" + roomIndex + "-P" + p));
          }

          String prompt = "Prompt for room " + roomIndex;
          rooms.submitInput(
              opened.roomId(),
              opened.hostToken(),
              UUID.randomUUID(),
              "start_round",
              json.valueToTree(Map.of("prompt", prompt)));

          for (int p = 0; p < players.size(); p++) {
            JoinedRoom player = players.get(p);
            RoomViewSnapshot view =
                rooms.submitInput(
                    opened.roomId(),
                    player.resumeToken(),
                    UUID.randomUUID(),
                    "submit",
                    json.valueToTree(Map.of("text", "Room " + roomIndex + " answer " + p)));
            assertThat(view.view().get("prompt").stringValue()).isEqualTo(prompt);
          }

          // Every player resumes and votes for player 0 (except player 0 votes for player 1).
          RoomViewSnapshot votingHost = rooms.view(opened.roomId(), opened.hostToken());
          assertThat(votingHost.view().get("phase").stringValue()).isEqualTo("VOTING");
          String sub0 = findSubmission(votingHost.view(), "Room " + roomIndex + " answer 0");
          String sub1 = findSubmission(votingHost.view(), "Room " + roomIndex + " answer 1");

          // Player 0 trying to self-vote must always fail.
          assertThatThrownBy(() ->
                  rooms.submitInput(
                      opened.roomId(),
                      players.get(0).resumeToken(),
                      UUID.randomUUID(),
                      "vote",
                      json.valueToTree(Map.of("submissionId", sub0))))
              .isInstanceOf(RoomInputException.class);

          for (int p = 0; p < players.size(); p++) {
            JoinedRoom player = players.get(p);
            ResumedRoom resumed = rooms.resume(opened.roomId(), player.resumeToken());
            assertThat(resumed.participantId()).isEqualTo(player.participantId());
            String target = p == 0 ? sub1 : sub0;
            rooms.submitInput(
                opened.roomId(),
                player.resumeToken(),
                UUID.randomUUID(),
                "vote",
                json.valueToTree(Map.of("submissionId", target)));
          }

          RoomViewSnapshot reveal = rooms.view(opened.roomId(), opened.hostToken());
          assertThat(reveal.view().get("phase").stringValue()).isEqualTo("REVEAL");
          assertThat(reveal.view().get("winners").get(0).stringValue()).isEqualTo(sub0);

          // Player 0 gets 3 votes (300) + winner bonus (200) = 500; player 1 gets 1 vote = 100.
          List<LeaderboardEntry> board = leaderboard.top(session.getId());
          assertThat(board)
              .containsExactly(
                  new LeaderboardEntry(players.get(0).participantId(), 500L, 1),
                  new LeaderboardEntry(players.get(1).participantId(), 100L, 2));
          return null;
        });
      }
      for (Future<Void> future : pool.invokeAll(tasks)) {
        future.get();
      }

      assertThat(meters.get("olly.rooms.opened").counter().count()).isEqualTo(roomCount);
      assertThat(
              meters.get("olly.rooms.inputs.rejected").tag("reason", "invalid").counter().count())
          .isEqualTo(roomCount);
      assertThat(meters.get("olly.rooms.transitions").tag("type", "open").counter().count())
          .isEqualTo(roomCount);
      assertThat(meters.get("olly.rooms.transitions").tag("type", "join").counter().count())
          .isEqualTo(roomCount * 4);
    } finally {
      engine.stop();
    }
  }

  @Test
  void recoversMidRoundPromptGameAndResumeTokensOnFreshEngineAfterFailover() {
    MutableClock clock = new MutableClock(T0);
    RoomStateStore sharedStore = TestRoomStateStore.inMemory();

    // Node 1 opens room, joins 3 players, starts round with 30s submit deadline, 2 players submit.
    RoomRouter router1 = TestRoomRouter.local();
    RoomCommandTracker tracker1 = new RoomCommandTracker();
    RoomEngine node1 =
        new RoomEngine(
            router1,
            sharedStore,
            games,
            leaderboard,
            noopPubSub(),
            tracker1,
            json,
            clock,
            new SimpleMeterRegistry());
    node1.start();
    RoomService service1 =
        new RoomService(
            sessions,
            games,
            router1,
            sharedStore,
            tracker1,
            () -> TenantContext.DEFAULT_TENANT_ID,
            json,
            clock);

    Session session = sessions.create(SessionKind.PROMPT);
    OpenedRoom opened = service1.openForSession(session.getId());
    JoinedRoom alice = service1.joinByCode(session.getJoinCode(), "Alice");
    JoinedRoom bob = service1.joinByCode(session.getJoinCode(), "Bob");
    JoinedRoom carol = service1.joinByCode(session.getJoinCode(), "Carol");

    service1.submitInput(
        opened.roomId(),
        opened.hostToken(),
        UUID.randomUUID(),
        "start_round",
        json.valueToTree(
            Map.of("prompt", "Failover prompt?", "submitSeconds", 30, "voteSeconds", 30)));
    service1.submitInput(
        opened.roomId(),
        alice.resumeToken(),
        UUID.randomUUID(),
        "submit",
        json.valueToTree(Map.of("text", "Alice survived")));
    service1.submitInput(
        opened.roomId(),
        bob.resumeToken(),
        UUID.randomUUID(),
        "submit",
        json.valueToTree(Map.of("text", "Bob survived")));
    node1.stop();

    // Node 2 boots with ONLY the shared RoomStateStore; deadline fires and advances to VOTING.
    RoomRouter router2 = TestRoomRouter.local();
    RoomCommandTracker tracker2 = new RoomCommandTracker();
    SimpleMeterRegistry meters2 = new SimpleMeterRegistry();
    RoomEngine node2 =
        new RoomEngine(
            router2, sharedStore, games, leaderboard, noopPubSub(), tracker2, json, clock, meters2);
    node2.start();
    RoomService service2 =
        new RoomService(
            sessions,
            games,
            router2,
            sharedStore,
            tracker2,
            () -> TenantContext.DEFAULT_TENANT_ID,
            json,
            clock);
    try {
      clock.advanceSeconds(30);
      node2.tickDueRooms();

      // Original resume tokens work immediately on Node 2.
      ResumedRoom carolResumed = service2.resume(opened.roomId(), carol.resumeToken());
      assertThat(carolResumed.view().get("phase").stringValue()).isEqualTo("VOTING");
      assertThat(meters2.get("olly.rooms.transitions").tag("type", "tick").counter().count())
          .isEqualTo(1.0);

      String aliceSub = findSubmission(carolResumed.view(), "Alice survived");
      String bobSub = findSubmission(carolResumed.view(), "Bob survived");
      service2.submitInput(
          opened.roomId(),
          alice.resumeToken(),
          UUID.randomUUID(),
          "vote",
          json.valueToTree(Map.of("submissionId", bobSub)));
      service2.submitInput(
          opened.roomId(),
          bob.resumeToken(),
          UUID.randomUUID(),
          "vote",
          json.valueToTree(Map.of("submissionId", aliceSub)));
      service2.submitInput(
          opened.roomId(),
          carol.resumeToken(),
          UUID.randomUUID(),
          "vote",
          json.valueToTree(Map.of("submissionId", aliceSub)));

      RoomViewSnapshot reveal = service2.view(opened.roomId(), opened.hostToken());
      assertThat(reveal.view().get("phase").stringValue()).isEqualTo("REVEAL");
      assertThat(leaderboard.top(session.getId()))
          .containsExactly(
              new LeaderboardEntry(alice.participantId(), 400L, 1),
              new LeaderboardEntry(bob.participantId(), 100L, 2));
    } finally {
      node2.stop();
    }
  }

  private static String findSubmission(JsonNode view, String text) {
    for (JsonNode item : view.get("submissions")) {
      if (text.equals(item.get("text").stringValue())) {
        return item.get("id").stringValue();
      }
    }
    throw new AssertionError("Submission not found: " + text);
  }

  private static PubSub noopPubSub() {
    return new PubSub() {
      @Override
      public void publish(String channel, byte[] payload) {}

      @Override
      public Subscription subscribe(String channel, Consumer<byte[]> listener) {
        return () -> {};
      }
    };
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
