package io.github.olly_org.olly.room;

import io.github.olly_org.olly.session.SessionKind;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Deterministic test game exercising join, per-viewer secrets, validation, scoring and absolute
 * deadlines.
 */
public final class TestCounterRoomGame implements RoomGame<TestCounterRoomGame.State> {
  private final SessionKind kind;
  private final JsonMapper json = JsonMapper.builder().build();

  public TestCounterRoomGame(SessionKind kind) {
    this.kind = kind;
  }

  @Override
  public SessionKind kind() {
    return kind;
  }

  @Override
  public RoomTransition<State> initialState(UUID roomId, Instant now) {
    return RoomTransition.of(new State("LOBBY", Map.of(), Map.of(), null, 0));
  }

  @Override
  public RoomTransition<State> onJoin(State state, Participant participant, Instant now) {
    Map<UUID, String> players = new LinkedHashMap<>(state.players());
    players.put(participant.id(), participant.displayName());
    Map<UUID, String> secrets = new LinkedHashMap<>(state.secrets());
    secrets.put(participant.id(), "secret-" + participant.displayName());
    return RoomTransition.withDeadline(
        new State(state.phase(), players, secrets, state.deadline(), state.ticks()),
        state.deadline());
  }

  @Override
  public RoomTransition<State> onInput(State state, RoomInput input, Instant now) {
    return switch (input.kind()) {
      case "start_timer" -> {
        if (!(input.actor() instanceof Viewer.Host)) {
          throw new RoomInputException("Only the host can start the timer.");
        }
        long millis = input.payload().path("durationMillis").asLong(1000);
        Instant deadline = now.plusMillis(millis);
        yield RoomTransition.withDeadline(
            new State("TIMED", state.players(), state.secrets(), deadline, state.ticks()),
            deadline);
      }
      case "score" -> {
        if (!(input.actor() instanceof Viewer.Player player)) {
          throw new RoomInputException("Only players can score.");
        }
        long points = input.payload().path("points").asLong(100);
        if (points <= 0) {
          throw new RoomInputException("Points must be positive.");
        }
        yield RoomTransition.withPoints(
            state, state.deadline(), Map.of(player.participantId(), points));
      }
      default -> throw new RoomInputException("Unknown input '" + input.kind() + "'.");
    };
  }

  @Override
  public RoomTransition<State> onTick(State state, Instant now) {
    if (state.deadline() != null && !state.deadline().isAfter(now)) {
      return RoomTransition.of(
          new State("EXPIRED", state.players(), state.secrets(), null, state.ticks() + 1));
    }
    return RoomTransition.withDeadline(state, state.deadline());
  }

  @Override
  public JsonNode view(State state, Viewer viewer) {
    ObjectNode root = JsonNodeFactory.instance.objectNode();
    root.put("phase", state.phase());
    root.put("ticks", state.ticks());
    ArrayNode names = root.putArray("players");
    state.players().values().forEach(names::add);
    switch (viewer) {
      case Viewer.Host _ -> root.put("viewerRole", "HOST");
      case Viewer.Player player -> {
        root.put("viewerRole", "PLAYER");
        root.put("yourSecret", state.secrets().get(player.participantId()));
      }
    }
    return root;
  }

  @Override
  public byte[] serialize(State state) {
    return json.writeValueAsBytes(state);
  }

  @Override
  public State deserialize(byte[] bytes) {
    return json.readValue(bytes, State.class);
  }

  public record State(
      String phase,
      Map<UUID, String> players,
      Map<UUID, String> secrets,
      Instant deadline,
      int ticks) {}
}
