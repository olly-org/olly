package io.github.olly_org.olly.room;

import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.room.routing.RoomRouter;
import io.github.olly_org.olly.room.state.RoomSnapshot;
import io.github.olly_org.olly.room.state.RoomStateStore;
import io.github.olly_org.olly.session.Session;
import io.github.olly_org.olly.session.SessionNotFoundException;
import io.github.olly_org.olly.session.SessionService;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Application service for opening rooms, joining by code, resuming seats and sending inputs. */
@Service
public class RoomService {
  private final SessionService sessions;
  private final RoomGames games;
  private final RoomRouter router;
  private final RoomStateStore stateStore;
  private final RoomCommandTracker tracker;
  private final TenantContext tenants;
  private final JsonMapper json;
  private final Clock clock;

  RoomService(
      SessionService sessions,
      RoomGames games,
      RoomRouter router,
      RoomStateStore stateStore,
      RoomCommandTracker tracker,
      TenantContext tenants,
      JsonMapper json,
      Clock clock) {
    this.sessions = sessions;
    this.games = games;
    this.router = router;
    this.stateStore = stateStore;
    this.tracker = tracker;
    this.tenants = tenants;
    this.json = json;
    this.clock = clock;
  }

  /**
   * Opens an authoritative room for an open session whose kind has a registered {@link RoomGame}.
   */
  public OpenedRoom openForSession(UUID sessionId) {
    Session session =
        sessions.find(sessionId).orElseThrow(() -> new SessionNotFoundException(sessionId));
    if (session.getState() != Session.State.OPEN) {
      throw new RoomStateException("Session " + sessionId + " is closed.");
    }
    games.require(session.getKind());
    if (stateStore.findBySessionId(sessionId).isPresent()) {
      throw new RoomStateException("Session " + sessionId + " already has an active room.");
    }

    UUID roomId = Ids.newId();
    String hostToken = RoomTokens.generate();
    RoomCommand command =
        RoomCommand.open(
            Ids.newId(),
            session.getId(),
            session.getTenantId(),
            session.getKind().id(),
            RoomTokens.hash(hostToken),
            clock.instant());
    RoomCommandTracker.Outcome outcome = dispatch(roomId, command);
    return new OpenedRoom(
        roomId,
        session.getId(),
        session.getJoinCode(),
        session.getKind(),
        hostToken,
        outcome.version(),
        outcome.nextDeadline(),
        outcome.view());
  }

  /** Returns public metadata for a room in the current tenant. */
  public Optional<RoomSummary> find(UUID roomId) {
    UUID tenantId = tenants.currentTenantId();
    return stateStore
        .find(roomId)
        .filter(snapshot -> snapshot.tenantId().equals(tenantId))
        .map(this::toSummary);
  }

  /** Returns public metadata for a session's active room in the current tenant. */
  public Optional<RoomSummary> findBySessionId(UUID sessionId) {
    UUID tenantId = tenants.currentTenantId();
    return stateStore
        .findBySessionId(sessionId)
        .filter(snapshot -> snapshot.tenantId().equals(tenantId))
        .map(this::toSummary);
  }

  /** Joins an active room via its session join code and issues a participant resume token. */
  public JoinedRoom joinByCode(String joinCode, String displayName) {
    if (joinCode == null || joinCode.isBlank()) {
      throw new IllegalArgumentException("Join code must not be blank.");
    }
    Participant validated = new Participant(Ids.newId(), displayName, clock.instant());
    Session session =
        sessions
            .findByJoinCode(joinCode.strip())
            .orElseThrow(() ->
                new RoomNotFoundException(
                    "No open room matches join code '" + joinCode.strip() + "'."));
    RoomSnapshot snapshot =
        stateStore
            .findBySessionId(session.getId())
            .filter(room -> room.tenantId().equals(session.getTenantId()))
            .orElseThrow(() ->
                new RoomNotFoundException(
                    "No active room matches join code '" + joinCode.strip() + "'."));

    String resumeToken = RoomTokens.generate();
    RoomCommand command =
        RoomCommand.join(
            Ids.newId(),
            session.getTenantId(),
            validated.id(),
            validated.displayName(),
            RoomTokens.hash(resumeToken),
            validated.joinedAt());
    RoomCommandTracker.Outcome outcome = dispatch(snapshot.roomId(), command);
    return new JoinedRoom(
        snapshot.roomId(),
        snapshot.sessionId(),
        validated.id(),
        validated.displayName(),
        resumeToken,
        outcome.version(),
        outcome.nextDeadline(),
        outcome.view());
  }

  /**
   * Reconnects a host or participant to a room using their token and returns their current view.
   */
  public ResumedRoom resume(UUID roomId, String token) {
    RoomSnapshot snapshot = requireInTenant(roomId);
    RoomEnvelope envelope = json.readValue(snapshot.state(), RoomEnvelope.class);
    Viewer viewer = envelope.resolveActor(RoomTokens.hash(token));
    JsonNode view = projectView(snapshot, envelope, viewer);
    UUID participantId = null;
    String displayName = null;
    if (viewer instanceof Viewer.Player player) {
      participantId = player.participantId();
      displayName =
          envelope
              .participant(participantId)
              .map(RoomEnvelope.StoredParticipant::displayName)
              .orElse(null);
    }
    return new ResumedRoom(
        snapshot.roomId(),
        snapshot.sessionId(),
        viewer,
        participantId,
        displayName,
        snapshot.version(),
        snapshot.nextDeadline(),
        view);
  }

  /** Resolves a viewer for a room token, for authenticated connections such as WebSockets. */
  public Viewer authenticate(UUID roomId, String token) {
    RoomSnapshot snapshot = requireInTenant(roomId);
    RoomEnvelope envelope = json.readValue(snapshot.state(), RoomEnvelope.class);
    return envelope.resolveActor(RoomTokens.hash(token));
  }

  /** Returns the current personalized view for an authenticated viewer. */
  public Optional<RoomViewSnapshot> viewFor(UUID roomId, Viewer viewer) {
    return stateStore
        .find(roomId)
        .map(snapshot -> {
          RoomEnvelope envelope = json.readValue(snapshot.state(), RoomEnvelope.class);
          return new RoomViewSnapshot(
              snapshot.roomId(),
              snapshot.version(),
              snapshot.nextDeadline(),
              projectView(snapshot, envelope, viewer));
        });
  }

  /** Returns the current personalized view for a caller authenticated by room token. */
  public RoomViewSnapshot view(UUID roomId, String token) {
    RoomSnapshot snapshot = requireInTenant(roomId);
    RoomEnvelope envelope = json.readValue(snapshot.state(), RoomEnvelope.class);
    Viewer viewer = envelope.resolveActor(RoomTokens.hash(token));
    return new RoomViewSnapshot(
        snapshot.roomId(),
        snapshot.version(),
        snapshot.nextDeadline(),
        projectView(snapshot, envelope, viewer));
  }

  /** Routes a host or participant input to the room's authoritative owner. */
  public RoomViewSnapshot submitInput(
      UUID roomId, String token, UUID inputId, String kind, JsonNode payload) {
    if (inputId == null) {
      throw new IllegalArgumentException("inputId must not be null.");
    }
    if (kind == null || kind.isBlank()) {
      throw new IllegalArgumentException("Input kind must not be blank.");
    }
    RoomSnapshot snapshot = requireInTenant(roomId);
    String tokenHash = RoomTokens.hash(token);
    RoomCommand command =
        RoomCommand.input(
            Ids.newId(),
            snapshot.tenantId(),
            inputId,
            tokenHash,
            kind.strip(),
            payload,
            clock.instant());
    RoomCommandTracker.Outcome outcome = dispatch(roomId, command);
    return new RoomViewSnapshot(roomId, outcome.version(), outcome.nextDeadline(), outcome.view());
  }

  private RoomCommandTracker.Outcome dispatch(UUID roomId, RoomCommand command) {
    RoomCommand routed = command.withReplyTo(tracker.nodeId());
    CompletableFuture<RoomCommandTracker.Outcome> future = tracker.register(routed.commandId());
    try {
      router.route(roomId, json.writeValueAsBytes(routed));
    } catch (RuntimeException e) {
      tracker.cancel(routed.commandId());
      throw e;
    }
    return tracker.await(routed.commandId(), future);
  }

  private RoomSnapshot requireInTenant(UUID roomId) {
    UUID tenantId = tenants.currentTenantId();
    return stateStore
        .find(roomId)
        .filter(snapshot -> snapshot.tenantId().equals(tenantId))
        .orElseThrow(() -> new RoomNotFoundException(roomId));
  }

  private RoomSummary toSummary(RoomSnapshot snapshot) {
    RoomEnvelope envelope = json.readValue(snapshot.state(), RoomEnvelope.class);
    return new RoomSummary(
        snapshot.roomId(),
        snapshot.sessionId(),
        snapshot.kind(),
        snapshot.version(),
        envelope.participants().size(),
        snapshot.nextDeadline());
  }

  @SuppressWarnings("unchecked")
  private <S> JsonNode projectView(RoomSnapshot snapshot, RoomEnvelope envelope, Viewer viewer) {
    RoomGame<S> game = (RoomGame<S>) games.require(snapshot.kind());
    S state = game.deserialize(envelope.gameState());
    return game.view(state, viewer);
  }
}
