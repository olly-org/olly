package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.realtime.pubsub.PubSub;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.FluxSink;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.json.JsonMapper;

/**
 * Follows one interaction's snapshots as they're published. Every feed completes when the
 * application stops, so open streams don't hold up a graceful shutdown.
 */
@Component
class TallyFeed implements SmartLifecycle {
  private volatile Sinks.Empty<Void> stopped = Sinks.empty();
  private volatile boolean running;
  private final PubSub pubSub;
  private final TallyView view;
  private final JsonMapper json;

  TallyFeed(PubSub pubSub, TallyView view, JsonMapper json) {
    this.pubSub = pubSub;
    this.view = view;
    this.json = json;
  }

  /**
   * Emits the stored snapshot, if any, then each newer one. Snapshots are never emitted out of
   * order, and a subscriber that falls behind gets only the newest one waiting, not a backlog.
   */
  Flux<TallySnapshot> follow(UUID interactionId) {
    return Flux.defer(() -> {
      Sinks.Empty<Void> untilStopped = stopped;
      AtomicLong newest = new AtomicLong();
      return Flux.<TallySnapshot>create(
              sink -> {
                PubSub.Subscription subscription =
                    pubSub.subscribe(
                        TallySnapshot.channel(interactionId),
                        payload -> sink.next(json.readValue(payload, TallySnapshot.class)));
                sink.onDispose(subscription::close);
                view.latest(interactionId).ifPresent(sink::next);
              },
              FluxSink.OverflowStrategy.LATEST)
          .filter(snapshot -> snapshot.seq() > newest.get())
          .doOnNext(snapshot -> newest.set(snapshot.seq()))
          .takeUntilOther(untilStopped.asMono());
    });
  }

  @Override
  public synchronized void start() {
    if (!running) {
      stopped = Sinks.empty();
      running = true;
    }
  }

  @Override
  public synchronized void stop() {
    running = false;
    stopped.tryEmitEmpty();
  }

  @Override
  public boolean isRunning() {
    return running;
  }
}
