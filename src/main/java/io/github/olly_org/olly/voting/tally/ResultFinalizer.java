package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.session.InteractionClosed;
import io.github.olly_org.olly.voting.InteractionResultFinalized;
import io.github.olly_org.olly.voting.leaderboard.LeaderboardService;
import io.github.olly_org.olly.voting.result.InteractionResult;
import io.github.olly_org.olly.voting.result.ResultService;
import io.github.olly_org.olly.voting.stage.Outcome;
import io.github.olly_org.olly.voting.stage.Recipe;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Makes a closed interaction's result final once votes received before the close have had the grace
 * period to arrive: it resolves the final counts with the kind's {@link Recipe#resolver()}, awards
 * points with {@link Recipe#scorer()}, saves the result and publishes the final snapshot.
 */
@ConditionalOnRole(Role.CORE)
@Component
class ResultFinalizer {
  private static final Logger logger = LoggerFactory.getLogger(ResultFinalizer.class);

  private final LiveTally tally;
  private final ResultService results;
  private final LeaderboardService leaderboard;
  private final TaskScheduler scheduler;
  private final ApplicationEventPublisher events;
  private final TransactionTemplate transactions;
  private final Duration grace;

  ResultFinalizer(
      LiveTally tally,
      ResultService results,
      LeaderboardService leaderboard,
      TaskScheduler scheduler,
      ApplicationEventPublisher events,
      TransactionTemplate transactions,
      OllyProperties olly) {
    this.tally = tally;
    this.results = results;
    this.leaderboard = leaderboard;
    this.scheduler = scheduler;
    this.events = events;
    this.transactions = transactions;
    this.grace = olly.voting().closeGrace();
  }

  @ApplicationModuleListener
  void on(InteractionClosed event) {
    scheduler.schedule(() -> finalizeResult(event), event.closedAt().plus(grace));
  }

  void finalizeResult(InteractionClosed event) {
    tally
        .finish(event.interactionId(), event.closedAt())
        .ifPresentOrElse(
            finished -> {
              Map<String, Long> counts = finished.snapshot().counts();
              Outcome outcome = finished.recipe().resolver().resolve(counts, finished.context());
              Map<UUID, Long> points =
                  finished.recipe().scorer().score(finished.votes(), outcome, finished.context());
              transactions.executeWithoutResult(_ -> {
                InteractionResult stored =
                    results.record(event.interactionId(), event.tenantId(), counts, outcome);
                if (!points.isEmpty() && finished.sessionId() != null) {
                  leaderboard.award(finished.sessionId(), event.tenantId(), points);
                }
                events.publishEvent(
                    new InteractionResultFinalized(
                        event.interactionId(),
                        finished.sessionId(),
                        event.tenantId(),
                        counts,
                        outcome.winners(),
                        points,
                        stored.finalizedAt()));
              });
              tally.publish(finished.snapshot());
            },
            () ->
                logger.warn(
                    "No votes are held for interaction {}, so it has no result. Its kind has no"
                        + " recipe, or this instance restarted while it was open.",
                    event.interactionId()));
  }
}
