package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.voting.ingest.Vote;
import io.github.olly_org.olly.voting.ingest.VoteLog;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.context.SmartLifecycle;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Counts each participant's current choice from the vote log and publishes a snapshot of every
 * interaction whose counts changed, at most every {@value #PUBLISH_INTERVAL_MS} ms.
 */
@ConditionalOnRole(Role.CORE)
@Component
class LiveTally implements SmartLifecycle {
  static final long PUBLISH_INTERVAL_MS = 250;

  private final Map<UUID, Counts> tallies = new ConcurrentHashMap<>();
  private final VoteLog log;
  private final TallyView view;
  private final PubSub pubSub;
  private final JsonMapper json;
  private VoteLog.Subscription subscription;

  LiveTally(VoteLog log, TallyView view, PubSub pubSub, JsonMapper json) {
    this.log = log;
    this.view = view;
    this.pubSub = pubSub;
    this.json = json;
  }

  @Override
  public synchronized void start() {
    subscription = log.subscribe(this::count);
  }

  @Override
  public synchronized void stop() {
    if (subscription != null) {
      subscription.close();
      subscription = null;
    }
  }

  @Override
  public synchronized boolean isRunning() {
    return subscription != null;
  }

  @ApplicationModuleListener
  void on(InteractionOpened event) {
    counts(event.interactionId()).offer(event.choices());
  }

  void count(Vote vote) {
    counts(vote.interactionId()).count(vote);
  }

  @Scheduled(fixedDelay = PUBLISH_INTERVAL_MS)
  synchronized void publishChanges() {
    tallies.values().forEach(counts -> counts.snapshotIfChanged().ifPresent(this::publish));
  }

  private void publish(TallySnapshot snapshot) {
    view.put(snapshot);
    pubSub.publish(
        TallySnapshot.channel(snapshot.interactionId()), json.writeValueAsBytes(snapshot));
  }

  private Counts counts(UUID interactionId) {
    return tallies.computeIfAbsent(interactionId, Counts::new);
  }

  /** One interaction's counts. Votes arrive on many threads; snapshots are taken on one. */
  private static final class Counts {
    private final UUID interactionId;
    private final Map<String, LongAdder> byChoice = new ConcurrentHashMap<>();
    private final Map<UUID, String> currentChoice = new ConcurrentHashMap<>();
    private final AtomicBoolean changed = new AtomicBoolean();
    private long seq;

    Counts(UUID interactionId) {
      this.interactionId = interactionId;
    }

    /** Adds choices with no votes yet, so snapshots list them with a count of zero. */
    void offer(Set<String> choices) {
      choices.forEach(this::adder);
      changed.set(true);
    }

    /** A participant's new vote replaces their previous one. */
    void count(Vote vote) {
      currentChoice.compute(
          vote.participantId(),
          (participant, previous) -> {
            if (!vote.choice().equals(previous)) {
              adder(vote.choice()).increment();
              if (previous != null) {
                adder(previous).decrement();
              }
              changed.set(true);
            }
            return vote.choice();
          });
    }

    Optional<TallySnapshot> snapshotIfChanged() {
      if (!changed.getAndSet(false)) {
        return Optional.empty();
      }
      Map<String, Long> counts = new HashMap<>();
      byChoice.forEach((choice, adder) -> counts.put(choice, adder.sum()));
      return Optional.of(new TallySnapshot(interactionId, ++seq, counts));
    }

    private LongAdder adder(String choice) {
      return byChoice.computeIfAbsent(choice, _ -> new LongAdder());
    }
  }
}
