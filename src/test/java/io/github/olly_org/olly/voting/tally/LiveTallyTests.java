package io.github.olly_org.olly.voting.tally;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.voting.ingest.Vote;
import io.github.olly_org.olly.voting.ingest.VoteLog;
import io.github.olly_org.olly.voting.stage.TestRecipes;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class LiveTallyTests {
  private static final UUID INTERACTION = UUID.randomUUID();
  private static final Set<String> CHOICES = Set.of("1", "2", "3");

  private final TestVoteLog log = new TestVoteLog();
  private final TallyView view = new InMemoryTallyView();
  private final List<byte[]> published = new CopyOnWriteArrayList<>();
  private final JsonMapper json = JsonMapper.builder().build();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private LiveTally tally;

  @BeforeEach
  void setUp() {
    PubSub pubSub = new RecordingPubSub(TallySnapshot.channel(INTERACTION), published);
    tally = new LiveTally(log, TestRecipes.builtIn(), view, pubSub, json, meters);
    tally.start();
    tally.on(
        new InteractionOpened(
            INTERACTION,
            UUID.randomUUID(),
            UUID.randomUUID(),
            InteractionKind.POLL,
            CHOICES,
            Instant.parse("2026-12-10T11:59:00Z"),
            null));
  }

  @AfterEach
  void tearDown() {
    tally.stop();
  }

  @Test
  void publishesZeroCountsOnceOpened() {
    tally.publishChanges();

    assertThat(latest()).isEqualTo(new TallySnapshot(INTERACTION, 1, counts(0, 0, 0)));
  }

  @Test
  void countsEachParticipantsLatestChoiceOnce() {
    UUID alice = UUID.randomUUID();
    UUID bob = UUID.randomUUID();

    log.append(vote(alice, "1"));
    log.append(vote(bob, "1"));
    log.append(vote(alice, "2"));
    log.append(vote(alice, "2"));
    tally.publishChanges();

    assertThat(latest().counts()).isEqualTo(counts(1, 1, 0));
  }

  @Test
  void publishesOnlyWhenCountsChange() {
    UUID alice = UUID.randomUUID();
    tally.publishChanges();
    tally.publishChanges();
    log.append(vote(alice, "3"));
    tally.publishChanges();
    log.append(vote(alice, "3"));
    tally.publishChanges();

    assertThat(published).hasSize(2);
    assertThat(meters.get("olly.tally.snapshots").counter().count()).isEqualTo(2);
    assertThat(latest()).isEqualTo(new TallySnapshot(INTERACTION, 2, counts(0, 0, 1)));
  }

  @Test
  void publishesTheSnapshotAsJsonOnTheInteractionsChannel() {
    log.append(vote(UUID.randomUUID(), "2"));
    tally.publishChanges();

    assertThat(json.readValue(published.getLast(), TallySnapshot.class)).isEqualTo(latest());
  }

  @Test
  void stopsCountingOnceStopped() {
    tally.stop();
    log.append(vote(UUID.randomUUID(), "1"));
    tally.publishChanges();

    assertThat(latest().counts()).isEqualTo(counts(0, 0, 0));
  }

  @RepeatedTest(5)
  void matchesARecountUnderConcurrentVoting() throws Exception {
    List<UUID> participants = IntStream.range(0, 200).mapToObj(_ -> UUID.randomUUID()).toList();
    Map<UUID, String> lastChoice = new ConcurrentHashMap<>();
    try (ExecutorService voters = Executors.newFixedThreadPool(8)) {
      for (UUID participant : participants) {
        voters.submit(() -> {
          for (int i = 0; i < 20; i++) {
            String choice = String.valueOf(ThreadLocalRandom.current().nextInt(1, 4));
            log.append(vote(participant, choice));
            lastChoice.put(participant, choice);
            if (i % 5 == 0) {
              tally.publishChanges();
            }
          }
        });
      }
    }
    tally.publishChanges();

    Map<String, Long> recount = new HashMap<>(counts(0, 0, 0));
    lastChoice.values().forEach(choice -> recount.merge(choice, 1L, Long::sum));
    assertThat(latest().counts()).isEqualTo(recount);
  }

  @Test
  void finishesWithOnlyTheVotesReceivedByTheClose() {
    Instant closedAt = Instant.parse("2026-12-10T12:00:00Z");
    UUID alice = UUID.randomUUID();
    UUID bob = UUID.randomUUID();
    UUID carol = UUID.randomUUID();
    log.append(vote(alice, "1", closedAt.minusSeconds(1)));
    log.append(vote(bob, "2", closedAt));
    log.append(vote(alice, "3", closedAt.plusMillis(1)));
    log.append(vote(carol, "3", closedAt.plusSeconds(1)));
    tally.publishChanges();

    TallySnapshot result = tally.finish(INTERACTION, closedAt).orElseThrow().snapshot();

    assertThat(result.counts()).isEqualTo(counts(1, 1, 0));
    assertThat(result.seq()).isEqualTo(latest().seq() + 1);
  }

  @Test
  void forgetsAnInteractionOnceFinished() {
    tally.publishChanges();
    int before = published.size();

    assertThat(tally.finish(INTERACTION, Instant.now())).isPresent();
    assertThat(tally.finish(INTERACTION, Instant.now())).isEmpty();
    tally.publishChanges();
    assertThat(published).hasSize(before);
  }

  @Test
  void hasNothingToFinishForUnknownInteractions() {
    assertThat(tally.finish(UUID.randomUUID(), Instant.now())).isEmpty();
  }

  private TallySnapshot latest() {
    return view.latest(INTERACTION).orElseThrow();
  }

  private static Vote vote(UUID participant, String choice) {
    return vote(participant, choice, Instant.now());
  }

  private static Vote vote(UUID participant, String choice, Instant receivedAt) {
    return new Vote(
        UUID.randomUUID(), INTERACTION, InteractionKind.POLL, participant, choice, receivedAt);
  }

  private static Map<String, Long> counts(long one, long two, long three) {
    return Map.of("1", one, "2", two, "3", three);
  }

  /** Delivers on the caller's thread, like the in-memory log. */
  private static final class TestVoteLog implements VoteLog {
    private final List<Consumer<Vote>> consumers = new CopyOnWriteArrayList<>();

    @Override
    public void append(Vote vote) {
      consumers.forEach(consumer -> consumer.accept(vote));
    }

    @Override
    public Subscription subscribe(Consumer<Vote> consumer) {
      consumers.add(consumer);
      return () -> consumers.remove(consumer);
    }
  }

  private record RecordingPubSub(String channel, List<byte[]> published) implements PubSub {
    @Override
    public void publish(String channel, byte[] payload) {
      assertThat(channel).isEqualTo(this.channel);
      published.add(payload);
    }

    @Override
    public Subscription subscribe(String channel, Consumer<byte[]> listener) {
      throw new UnsupportedOperationException();
    }
  }
}
