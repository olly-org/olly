package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.voting.ingest.Vote;
import io.github.olly_org.olly.voting.ingest.VoteLog;
import io.github.olly_org.olly.voting.stage.Aggregate;
import io.github.olly_org.olly.voting.stage.Recipe;
import io.github.olly_org.olly.voting.stage.Recipes;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.context.SmartLifecycle;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Counts the vote log with each kind's {@link Recipe#aggregator()} and publishes a snapshot of
 * every interaction whose counts changed, at most every {@value #PUBLISH_INTERVAL_MS} ms.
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
  private VoteLog.Subscription subscription;

  LiveTally(VoteLog log, Recipes recipes, TallyView view, PubSub pubSub, JsonMapper json) {
    this.log = log;
    this.recipes = recipes;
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
    if (recipes.find(event.kind()).isPresent()) {
      live(event.interactionId(), event.kind()).offer(event.choices());
    }
  }

  void count(Vote vote) {
    live(vote.interactionId(), vote.kind()).apply(vote);
  }

  @Scheduled(fixedDelay = PUBLISH_INTERVAL_MS)
  synchronized void publishChanges() {
    tallies.values().forEach(live -> live.snapshotIfChanged().ifPresent(this::publish));
  }

  private void publish(TallySnapshot snapshot) {
    view.put(snapshot);
    pubSub.publish(
        TallySnapshot.channel(snapshot.interactionId()), json.writeValueAsBytes(snapshot));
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
          return new Live(id, recipe.aggregator().start());
        });
  }

  /** One interaction's count, plus what has changed since its last snapshot. */
  private static final class Live {
    private final UUID interactionId;
    private final Aggregate aggregate;
    private final Set<String> offered = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean changed = new AtomicBoolean();
    private long seq;

    Live(UUID interactionId, Aggregate aggregate) {
      this.interactionId = interactionId;
      this.aggregate = aggregate;
    }

    /** Adds choices with no votes yet, so snapshots list them with a count of zero. */
    void offer(Set<String> choices) {
      offered.addAll(choices);
      changed.set(true);
    }

    void apply(Vote vote) {
      if (aggregate.apply(vote)) {
        changed.set(true);
      }
    }

    Optional<TallySnapshot> snapshotIfChanged() {
      if (!changed.getAndSet(false)) {
        return Optional.empty();
      }
      Map<String, Long> counts = new HashMap<>();
      offered.forEach(choice -> counts.put(choice, 0L));
      counts.putAll(aggregate.counts());
      return Optional.of(new TallySnapshot(interactionId, ++seq, counts));
    }
  }
}
