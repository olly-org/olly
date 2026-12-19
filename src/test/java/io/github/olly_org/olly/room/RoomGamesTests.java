package io.github.olly_org.olly.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.room.state.RoomSnapshot;
import io.github.olly_org.olly.session.SessionKind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

class RoomGamesTests {
  private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");

  @Test
  void looksUpRegisteredGamesAndReportsUnknownKinds() {
    RoomGame<String> prompt = stubGame(SessionKind.PROMPT);
    RoomGame<String> bingo = stubGame(new SessionKind("acme.bingo"));
    RoomGames registry = new RoomGames(List.of(prompt, bingo));

    assertThat(registry.find(SessionKind.PROMPT)).contains(prompt);
    assertThat(registry.require(new SessionKind("acme.bingo"))).isSameAs(bingo);
    assertThat(registry.all()).containsExactlyInAnyOrder(prompt, bingo);
    assertThatThrownBy(() -> registry.require(SessionKind.QUIZ))
        .isInstanceOf(UnknownRoomGameException.class)
        .hasMessage(
            "No room game is registered for session kind 'quiz'. Available: acme.bingo, prompt.");
  }

  @Test
  void rejectsDuplicateRegistrationsForTheSameKind() {
    assertThatThrownBy(() ->
            new RoomGames(List.of(stubGame(SessionKind.PROMPT), stubGame(SessionKind.PROMPT))))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("prompt");
  }

  @Test
  void validatesParticipantInputAndSnapshotInvariants() {
    Participant player = new Participant(UUID.randomUUID(), "  Alice  ", NOW);
    assertThat(player.displayName()).isEqualTo("Alice");
    assertThatThrownBy(() -> new Participant(UUID.randomUUID(), "   ", NOW))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() ->
            new Participant(
                UUID.randomUUID(), "a".repeat(Participant.MAX_DISPLAY_NAME_LENGTH + 1), NOW))
        .isInstanceOf(IllegalArgumentException.class);

    RoomInput input = new RoomInput(UUID.randomUUID(), Viewer.host(), " start ", null, NOW);
    assertThat(input.kind()).isEqualTo("start");
    assertThat(input.payload().isObject()).isTrue();
    assertThatThrownBy(() -> new RoomInput(UUID.randomUUID(), Viewer.host(), " ", null, NOW))
        .isInstanceOf(IllegalArgumentException.class);

    byte[] raw = "v1".getBytes(StandardCharsets.UTF_8);
    RoomSnapshot snapshot =
        new RoomSnapshot(
            UUID.randomUUID(),
            UUID.randomUUID(),
            TenantContext.DEFAULT_TENANT_ID,
            SessionKind.PROMPT,
            1,
            raw,
            null,
            NOW);
    raw[0] = 'X';
    assertThat(new String(snapshot.state(), StandardCharsets.UTF_8)).isEqualTo("v1");
    assertThatThrownBy(() ->
            new RoomSnapshot(
                UUID.randomUUID(),
                UUID.randomUUID(),
                TenantContext.DEFAULT_TENANT_ID,
                SessionKind.PROMPT,
                0,
                raw,
                null,
                NOW))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static RoomGame<String> stubGame(SessionKind kind) {
    return new RoomGame<>() {
      @Override
      public SessionKind kind() {
        return kind;
      }

      @Override
      public RoomTransition<String> initialState(UUID roomId, Instant now) {
        return RoomTransition.of("init");
      }

      @Override
      public RoomTransition<String> onJoin(String state, Participant participant, Instant now) {
        return RoomTransition.of(state);
      }

      @Override
      public RoomTransition<String> onInput(String state, RoomInput input, Instant now) {
        return RoomTransition.of(state);
      }

      @Override
      public RoomTransition<String> onTick(String state, Instant now) {
        return RoomTransition.of(state);
      }

      @Override
      public JsonNode view(String state, Viewer viewer) {
        return JsonNodeFactory.instance.objectNode();
      }

      @Override
      public byte[] serialize(String state) {
        return state.getBytes(StandardCharsets.UTF_8);
      }

      @Override
      public String deserialize(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
      }
    };
  }
}
