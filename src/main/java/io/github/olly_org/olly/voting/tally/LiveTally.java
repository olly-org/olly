package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.OllyProperties.EventLogSettings;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.voting.ingest.Vote;
import io.github.olly_org.olly.voting.ingest.VoteLog;
import io.github.olly_org.olly.voting.stage.Aggregate;
import io.github.olly_org.olly.voting.stage.Recipe;
import io.github.olly_org.olly.voting.stage.Recipes;
import io.github.olly_org.olly.voting.stage.ResolutionContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.SmartLifecycle;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Counts the vote log with each kind's {@link Recipe#aggregator()} and publishes a snapshot of
 * every interaction whose counts changed, at most every {@value #PUBLISH_INTERVAL_MS} ms. Each
 * interaction's votes are kept until it {@link #finish finishes}, so its final counts can leave out
 * votes received after it closed.
 */
@ConditionalOnRole(Role.CORE)
@Component
class LiveTally implements SmartLifecycle {
  static final long PUBLISH_INTERVAL_MS = 250;

  private final Map<UUID, Live> tallies = new ConcurrentHashMap<>();
  private final VoteLog log;
  private final Recipes recipes;
  private final TallyView view;
  private final PubSub pubSub;
  private final JsonMapper json;
  private final Counter published;
  private final boolean publishLiveSnapshots;
  private VoteLog.Subscription subscription;

  @Autowired
  LiveTally(
      VoteLog log,
      Recipes recipes,
      TallyView view,
      PubSub pubSub,
      JsonMapper json,
      MeterRegistry meters,
      OllyProperties olly) {
    this(
        log,
        recipes,
        view,
        pubSub,
        json,
        meters,
        olly.eventLog().type() != EventLogSettings.Type.KAFKA);
  }

  LiveTally(
      VoteLog log,
      Recipes recipes,
      TallyView view,
      PubSub pubSub,
      JsonMapper json,
      MeterRegistry meters) {
    this(log, recipes, view, pubSub, json, meters, true);
  }

  private LiveTally(
      VoteLog log,
      Recipes recipes,
      TallyView view,
      PubSub pubSub,
      JsonMapper json,
      MeterRegistry meters,
      boolean publishLiveSnapshots) {
    this.log = log;
    this.recipes = recipes;
    this.view = view;
    this.pubSub = pubSub;
    this.json = json;
    this.publishLiveSnapshots = publishLiveSnapshots;
    this.published =
        Counter.builder("olly.tally.snapshots")
            .description("Tally snapshots published")
            .register(meters);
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
    if (recipes.find(event.kind()).isPresent()) {
      Live live = live(event.interactionId(), event.kind());
      live.opened(event.sessionId(), event.openedAt(), event.correctChoice());
      live.offer(event.choices());
    }
  }

  void count(Vote vote) {
    live(vote.interactionId(), vote.kind()).apply(vote);
  }

  @Scheduled(fixedDelay = PUBLISH_INTERVAL_MS)
  synchronized void publishChanges() {
    if (!publishLiveSnapshots) {
      return;
    }
    tallies.values().forEach(live -> live.snapshotIfChanged().ifPresent(this::publish));
  }

  /**
   * Stops tallying the interaction and returns its final count of the votes received at or before
   * closedAt, or empty if this instance holds none of its votes.
   */
  synchronized Optional<Finished> finish(UUID interactionId, Instant closedAt) {
    Live live = tallies.remove(interactionId);
    if (live == null) {
      return Optional.empty();
    }
    long minSeq = view.latest(interactionId).map(TallySnapshot::seq).orElse(0L);
    return Optional.of(live.finish(closedAt, minSeq));
  }

  void publish(TallySnapshot snapshot) {
    view.put(snapshot);
    pubSub.publish(
        TallySnapshot.channel(snapshot.interactionId()), json.writeValueAsBytes(snapshot));
    published.increment();
  }

  private Live live(UUID interactionId, InteractionKind kind) {
    return tallies.computeIfAbsent(
        interactionId,
        id -> {
          Recipe recipe =
              recipes
                  .find(kind)
                  .orElseThrow(() ->
                      new IllegalStateException("No recipe for interaction kind '" + kind + "'."));
          return new Live(id, recipe);
        });
  }

  /** A finished interaction's final snapshot, counted votes, scoring context and recipe. */
  record Finished(
      TallySnapshot snapshot,
      Recipe recipe,
      UUID sessionId,
      Map<UUID, Vote> votes,
      ResolutionContext context) {}

  /** One interaction's votes and count, plus what has changed since its last snapshot. */
  private static final class Live {
    private final UUID interactionId;
    private final Recipe recipe;
    private final Aggregate aggregate;
    private final Queue<Vote> votes = new ConcurrentLinkedQueue<>();
    private final Set<String> offered = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean changed = new AtomicBoolean();
    private volatile UUID sessionId;
    private volatile Instant openedAt;
    private volatile String correctChoice;
    private long seq;

    Live(UUID interactionId, Recipe recipe) {
      this.interactionId = interactionId;
      this.recipe = recipe;
      this.aggregate = recipe.aggregator().start();
    }

    void opened(UUID sessionId, Instant openedAt, String correctChoice) {
      this.sessionId = sessionId;
      this.openedAt = openedAt;
      this.correctChoice = correctChoice;
    }

    /** Adds choices with no votes yet, so snapshots list them with a count of zero. */
    void offer(Set<String> choices) {
      offered.addAll(choices);
      changed.set(true);
    }

    void apply(Vote vote) {
      votes.add(vote);
      if (aggregate.apply(vote)) {
        changed.set(true);
      }
    }

    Optional<TallySnapshot> snapshotIfChanged() {
      if (!changed.getAndSet(false)) {
        return Optional.empty();
      }
      return Optional.of(new TallySnapshot(interactionId, ++seq, withOffered(aggregate)));
    }

    /**
     * Recounts the votes received at or before closedAt, in the order they arrived, so a vote
     * changed after the close still counts as it was.
     */
    Finished finish(Instant closedAt, long minSeq) {
      Aggregate recount = recipe.aggregator().start();
      votes.stream().filter(vote -> !vote.receivedAt().isAfter(closedAt)).forEach(recount::apply);
      seq = Math.max(seq, minSeq) + 1;
      TallySnapshot snapshot = new TallySnapshot(interactionId, seq, withOffered(recount));
      ResolutionContext context = new ResolutionContext(openedAt, closedAt, correctChoice);
      return new Finished(snapshot, recipe, sessionId, recount.votes(), context);
    }

    private Map<String, Long> withOffered(Aggregate aggregate) {
      Map<String, Long> counts = new HashMap<>();
      offered.forEach(choice -> counts.put(choice, 0L));
      counts.putAll(aggregate.counts());
      return counts;
    }
  }
}
