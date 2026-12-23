package io.github.olly_org.olly.room;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.realtime.pubsub.PubSub;
import io.github.olly_org.olly.room.routing.RoomRouter;
import io.github.olly_org.olly.room.state.RoomSnapshot;
import io.github.olly_org.olly.room.state.RoomStateStore;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.voting.leaderboard.LeaderboardService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Authoritative core processor for rooms. Subscribes to {@link RoomRouter}, applies game
 * transitions serially per room, persists snapshots to {@link RoomStateStore}, awards points to the
 * session leaderboard and publishes update notifications over {@link PubSub}.
 */
@ConditionalOnRole(Role.CORE)
@Component
class RoomEngine implements SmartLifecycle {
  private static final Logger logger = LoggerFactory.getLogger(RoomEngine.class);
  static final long TICK_INTERVAL_MS = 250;

  private final RoomRouter router;
  private final RoomStateStore stateStore;
  private final RoomGames games;
  private final LeaderboardService leaderboard;
  private final PubSub pubSub;
  private final RoomCommandTracker tracker;
  private final ApplicationEventPublisher events;
  private final TransactionOperations transactions;
  private final JsonMapper json;
  private final Clock clock;
  private final Counter roomsOpened;
  private final Map<RoomCommand.Type, Counter> transitions;
  private final Counter rejectedInvalid;
  private final Counter rejectedUnauthorized;
  private final Counter rejectedNotFound;
  private RoomRouter.Subscription subscription;

  @Autowired
  RoomEngine(
      RoomRouter router,
      RoomStateStore stateStore,
      RoomGames games,
      LeaderboardService leaderboard,
      PubSub pubSub,
      RoomCommandTracker tracker,
      ApplicationEventPublisher events,
      TransactionTemplate transactions,
      JsonMapper json,
      Clock clock,
      MeterRegistry meters) {
    this(
        router,
        stateStore,
        games,
        leaderboard,
        pubSub,
        tracker,
        events,
        (TransactionOperations) transactions,
        json,
        clock,
        meters);
  }

  RoomEngine(
      RoomRouter router,
      RoomStateStore stateStore,
      RoomGames games,
      LeaderboardService leaderboard,
      PubSub pubSub,
      RoomCommandTracker tracker,
      JsonMapper json,
      Clock clock,
      MeterRegistry meters) {
    this(
        router,
        stateStore,
        games,
        leaderboard,
        pubSub,
        tracker,
        event -> {},
        TransactionOperations.withoutTransaction(),
        json,
        clock,
        meters);
  }

  private RoomEngine(
      RoomRouter router,
      RoomStateStore stateStore,
      RoomGames games,
      LeaderboardService leaderboard,
      PubSub pubSub,
      RoomCommandTracker tracker,
      ApplicationEventPublisher events,
      TransactionOperations transactions,
      JsonMapper json,
      Clock clock,
      MeterRegistry meters) {
    this.router = router;
    this.stateStore = stateStore;
    this.games = games;
    this.leaderboard = leaderboard;
    this.pubSub = pubSub;
    this.tracker = tracker;
    this.events = events;
    this.transactions = transactions;
    this.json = json;
    this.clock = clock;
    this.roomsOpened =
        Counter.builder("olly.rooms.opened").description("Rooms opened").register(meters);
    this.transitions = new EnumMap<>(RoomCommand.Type.class);
    for (RoomCommand.Type type : RoomCommand.Type.values()) {
      this.transitions.put(
          type,
          Counter.builder("olly.rooms.transitions")
              .description("Room state transitions persisted")
              .tag("type", type.name().toLowerCase())
              .register(meters));
    }
    this.rejectedInvalid = rejectedCounter(meters, "invalid");
    this.rejectedUnauthorized = rejectedCounter(meters, "unauthorized");
    this.rejectedNotFound = rejectedCounter(meters, "not_found");
  }

  private static Counter rejectedCounter(MeterRegistry meters, String reason) {
    return Counter.builder("olly.rooms.inputs.rejected")
        .description("Room inputs rejected")
        .tag("reason", reason)
        .register(meters);
  }

  @Override
  public synchronized void start() {
    subscription = router.subscribe(this::handleRaw);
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

  @Scheduled(fixedDelay = TICK_INTERVAL_MS)
  void tickDueRooms() {
    if (!isRunning()) {
      return;
    }
    Instant now = clock.instant();
    for (UUID roomId : stateStore.findDueRooms(now)) {
      RoomCommand tick = RoomCommand.tick(Ids.newId(), now);
      router.route(roomId, json.writeValueAsBytes(tick));
    }
  }

  private void handleRaw(UUID roomId, byte[] raw) {
    RoomCommand command = json.readValue(raw, RoomCommand.class);
    try {
      RoomCommandTracker.Outcome outcome =
          switch (command.type()) {
            case OPEN -> handleOpen(roomId, command);
            case JOIN -> handleJoin(roomId, command);
            case INPUT -> handleInput(roomId, command);
            case TICK -> handleTick(roomId, command);
          };
      if (outcome != null) {
        tracker.succeed(command.commandId(), command.replyTo(), outcome);
      }
    } catch (RuntimeException e) {
      if (command.type() == RoomCommand.Type.INPUT) {
        recordRejectedInput(e);
      }
      tracker.fail(command.commandId(), command.replyTo(), e);
      if (command.type() == RoomCommand.Type.TICK) {
        logger.warn("Tick failed for room {}", roomId, e);
      }
    }
  }

  private void recordRejectedInput(RuntimeException error) {
    if (error instanceof InvalidRoomTokenException) {
      rejectedUnauthorized.increment();
    } else if (error instanceof RoomNotFoundException) {
      rejectedNotFound.increment();
    } else {
      rejectedInvalid.increment();
    }
  }

  @SuppressWarnings("unchecked")
  private <S> RoomCommandTracker.Outcome handleOpen(UUID roomId, RoomCommand command) {
    if (stateStore.findBySessionId(command.sessionId()).isPresent()) {
      throw new RoomStateException(
          "Session " + command.sessionId() + " already has an active room.");
    }
    SessionKind kind = new SessionKind(command.sessionKind());
    RoomGame<S> game = (RoomGame<S>) games.require(kind);
    RoomTransition<S> transition = game.initialState(roomId, command.timestamp());
    RoomEnvelope envelope =
        RoomEnvelope.initial(command.hostTokenHash(), game.serialize(transition.state()));
    RoomSnapshot snapshot =
        new RoomSnapshot(
            roomId,
            command.sessionId(),
            command.tenantId(),
            kind,
            1L,
            json.writeValueAsBytes(envelope),
            transition.nextDeadline(),
            command.timestamp());
    stateStore.save(snapshot);
    roomsOpened.increment();
    transitions.get(RoomCommand.Type.OPEN).increment();
    awardPoints(snapshot, transition);
    publishUpdate(snapshot);
    JsonNode view = game.view(transition.state(), Viewer.host());
    return new RoomCommandTracker.Outcome(
        roomId, snapshot.sessionId(), snapshot.version(), snapshot.nextDeadline(), view);
  }

  @SuppressWarnings("unchecked")
  private <S> RoomCommandTracker.Outcome handleJoin(UUID roomId, RoomCommand command) {
    RoomSnapshot existing = requireRoom(roomId, command.tenantId());
    RoomEnvelope envelope = json.readValue(existing.state(), RoomEnvelope.class);
    RoomGame<S> game = (RoomGame<S>) games.require(existing.kind());
    S current = game.deserialize(envelope.gameState());

    Participant participant =
        new Participant(command.participantId(), command.displayName(), command.timestamp());
    RoomTransition<S> transition = game.onJoin(current, participant, command.timestamp());
    RoomEnvelope nextEnvelope =
        envelope.withParticipant(
            participant, command.tokenHash(), game.serialize(transition.state()));
    RoomSnapshot next = nextSnapshot(existing, nextEnvelope, transition, command.timestamp());
    stateStore.save(next);
    transitions.get(RoomCommand.Type.JOIN).increment();
    awardPoints(next, transition);
    publishUpdate(next);
    JsonNode view = game.view(transition.state(), Viewer.player(participant.id()));
    return new RoomCommandTracker.Outcome(
        roomId, next.sessionId(), next.version(), next.nextDeadline(), view);
  }

  @SuppressWarnings("unchecked")
  private <S> RoomCommandTracker.Outcome handleInput(UUID roomId, RoomCommand command) {
    RoomSnapshot existing = requireRoom(roomId, command.tenantId());
    RoomEnvelope envelope = json.readValue(existing.state(), RoomEnvelope.class);
    Viewer actor = envelope.resolveActor(command.tokenHash());
    RoomGame<S> game = (RoomGame<S>) games.require(existing.kind());
    S current = game.deserialize(envelope.gameState());

    if (envelope.hasProcessedInput(command.inputId())) {
      return new RoomCommandTracker.Outcome(
          roomId,
          existing.sessionId(),
          existing.version(),
          existing.nextDeadline(),
          game.view(current, actor));
    }

    RoomInput input =
        new RoomInput(
            command.inputId(), actor, command.inputKind(), command.payload(), command.timestamp());
    RoomTransition<S> transition = game.onInput(current, input, command.timestamp());
    RoomEnvelope nextEnvelope =
        envelope.withInput(command.inputId(), game.serialize(transition.state()));
    RoomSnapshot next = nextSnapshot(existing, nextEnvelope, transition, command.timestamp());
    stateStore.save(next);
    transitions.get(RoomCommand.Type.INPUT).increment();
    awardPoints(next, transition);
    publishUpdate(next);
    JsonNode view = game.view(transition.state(), actor);
    return new RoomCommandTracker.Outcome(
        roomId, next.sessionId(), next.version(), next.nextDeadline(), view);
  }

  @SuppressWarnings("unchecked")
  private <S> RoomCommandTracker.Outcome handleTick(UUID roomId, RoomCommand command) {
    RoomSnapshot existing = stateStore.find(roomId).orElse(null);
    if (existing == null
        || existing.nextDeadline() == null
        || existing.nextDeadline().isAfter(command.timestamp())) {
      return null;
    }
    RoomEnvelope envelope = json.readValue(existing.state(), RoomEnvelope.class);
    RoomGame<S> game = (RoomGame<S>) games.require(existing.kind());
    S current = game.deserialize(envelope.gameState());

    RoomTransition<S> transition = game.onTick(current, command.timestamp());
    RoomEnvelope nextEnvelope = envelope.withGameState(game.serialize(transition.state()));
    RoomSnapshot next = nextSnapshot(existing, nextEnvelope, transition, command.timestamp());
    stateStore.save(next);
    transitions.get(RoomCommand.Type.TICK).increment();
    awardPoints(next, transition);
    publishUpdate(next);
    return new RoomCommandTracker.Outcome(
        roomId, next.sessionId(), next.version(), next.nextDeadline(), null);
  }

  private RoomSnapshot requireRoom(UUID roomId, UUID tenantId) {
    return stateStore
        .find(roomId)
        .filter(snapshot -> snapshot.tenantId().equals(tenantId))
        .orElseThrow(() -> new RoomNotFoundException(roomId));
  }

  private RoomSnapshot nextSnapshot(
      RoomSnapshot existing, RoomEnvelope envelope, RoomTransition<?> transition, Instant now) {
    return new RoomSnapshot(
        existing.roomId(),
        existing.sessionId(),
        existing.tenantId(),
        existing.kind(),
        existing.version() + 1,
        json.writeValueAsBytes(envelope),
        transition.nextDeadline(),
        now);
  }

  private void awardPoints(RoomSnapshot snapshot, RoomTransition<?> transition) {
    if (!transition.pointsAwarded().isEmpty()) {
      transactions.executeWithoutResult(_ -> {
        leaderboard.award(snapshot.sessionId(), snapshot.tenantId(), transition.pointsAwarded());
        events.publishEvent(
            new RoomRoundRevealed(
                snapshot.roomId(),
                snapshot.sessionId(),
                snapshot.tenantId(),
                snapshot.kind(),
                snapshot.version(),
                transition.pointsAwarded(),
                snapshot.updatedAt()));
      });
    }
  }

  private void publishUpdate(RoomSnapshot snapshot) {
    RoomUpdate update = new RoomUpdate(snapshot.roomId(), snapshot.version(), snapshot.updatedAt());
    pubSub.publish(RoomUpdate.channel(snapshot.roomId()), json.writeValueAsBytes(update));
  }
}
