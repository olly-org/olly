package io.github.olly_org.olly.room.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.room.Participant;
import io.github.olly_org.olly.room.RoomInput;
import io.github.olly_org.olly.room.RoomInputException;
import io.github.olly_org.olly.room.RoomTransition;
import io.github.olly_org.olly.room.Viewer;
import io.github.olly_org.olly.room.prompt.PromptState.Phase;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class PromptGameTests {
  private static final Instant T0 = Instant.parse("2026-12-19T12:00:00Z");

  private final JsonMapper json = JsonMapper.builder().build();
  private final PromptGame game = new PromptGame(new TextModerator(List.of()), json);
  private final UUID roomId = UUID.randomUUID();
  private final Participant alice = new Participant(UUID.randomUUID(), "Alice", T0);
  private final Participant bob = new Participant(UUID.randomUUID(), "Bob", T0);
  private final Participant carol = new Participant(UUID.randomUUID(), "Carol", T0);

  @Test
  void runsFullPromptRoundHidingAuthorsRejectingSelfVotesAndScoringAuthors() {
    PromptState state = game.initialState(roomId, T0).state();
    state = game.onJoin(state, alice, T0).state();

    // Cannot start with fewer than 2 players.
    PromptState onePlayer = state;
    assertThatThrownBy(() -> game.onInput(onePlayer, startRound("Worst superpower?"), T0))
        .isInstanceOf(RoomInputException.class)
        .hasMessageContaining("At least 2 players");

    state = game.onJoin(state, bob, T0).state();
    state = game.onJoin(state, carol, T0).state();

    RoomTransition<PromptState> started = game.onInput(state, startRound("Worst superpower?"), T0);
    state = started.state();
    assertThat(state.phase()).isEqualTo(Phase.SUBMITTING);
    assertThat(started.nextDeadline()).isEqualTo(T0.plusSeconds(60));

    // Alice submits: Bob's view must NEVER contain Alice's draft.
    state = game.onInput(state, submit(alice, "Soggy socks"), T0.plusSeconds(5)).state();
    JsonNode aliceSubView = game.view(state, Viewer.player(alice.id()));
    JsonNode bobSubView = game.view(state, Viewer.player(bob.id()));
    assertThat(aliceSubView.get("yourSubmission").get("text").stringValue())
        .isEqualTo("Soggy socks");
    assertThat(bobSubView.get("yourSubmission").isNull()).isTrue();
    assertThat(bobSubView.toString()).doesNotContain("Soggy socks");

    // Bob and Carol submit -> automatically advances to VOTING with vote deadline.
    state = game.onInput(state, submit(bob, "Infinite hiccups"), T0.plusSeconds(10)).state();
    RoomTransition<PromptState> voting =
        game.onInput(state, submit(carol, "Slow Wi-Fi"), T0.plusSeconds(12));
    state = voting.state();
    assertThat(state.phase()).isEqualTo(Phase.VOTING);
    assertThat(voting.nextDeadline()).isEqualTo(T0.plusSeconds(57));

    // Voting views hide authors completely and mark only the viewer's own submission.
    JsonNode aliceVoteView = game.view(state, Viewer.player(alice.id()));
    JsonNode hostVoteView = game.view(state, Viewer.host());
    assertThat(aliceVoteView.toString()).doesNotContain("authorId").doesNotContain("authorName");
    assertThat(hostVoteView.toString()).doesNotContain("authorId").doesNotContain("authorName");

    String aliceSubId = findSubmissionId(aliceVoteView, "Soggy socks");
    String bobSubId = findSubmissionId(aliceVoteView, "Infinite hiccups");
    String carolSubId = findSubmissionId(aliceVoteView, "Slow Wi-Fi");

    // Self-vote must be rejected.
    PromptState votingState = state;
    assertThatThrownBy(() -> game.onInput(votingState, vote(alice, aliceSubId), T0.plusSeconds(15)))
        .isInstanceOf(RoomInputException.class)
        .hasMessageContaining("own submission");

    // Alice -> Bob, Bob -> Carol, Carol -> Bob. Final vote auto-advances to REVEAL and awards
    // author points!
    state = game.onInput(state, vote(alice, bobSubId), T0.plusSeconds(16)).state();
    state = game.onInput(state, vote(bob, carolSubId), T0.plusSeconds(17)).state();
    RoomTransition<PromptState> reveal =
        game.onInput(state, vote(carol, bobSubId), T0.plusSeconds(18));
    state = reveal.state();

    assertThat(state.phase()).isEqualTo(Phase.REVEAL);
    assertThat(reveal.nextDeadline()).isNull();
    // Bob got 2 votes (200) + winner bonus (200) = 400; Carol got 1 vote = 100; Alice got 0.
    assertThat(reveal.pointsAwarded()).isEqualTo(Map.of(bob.id(), 400L, carol.id(), 100L));
    assertThat(state.winners()).containsExactly(bobSubId);

    JsonNode revealView = game.view(state, Viewer.host());
    assertThat(revealView.get("submissions").get(0).get("authorName").stringValue())
        .isEqualTo("Bob");
    assertThat(revealView.get("submissions").get(0).get("winner").asBoolean()).isTrue();
    assertThat(revealView.get("submissions").get(0).get("votes").asLong()).isEqualTo(2L);

    // Serialization round-trip preserves exact state.
    PromptState restored = game.deserialize(game.serialize(state));
    assertThat(restored).isEqualTo(state);
  }

  @Test
  void sharesWinnerBonusOnTiesAndAdvancesOnAbsoluteDeadlineTicks() {
    PromptState state = game.initialState(roomId, T0).state();
    state = game.onJoin(state, alice, T0).state();
    state = game.onJoin(state, bob, T0).state();
    state = game.onInput(state, startRound("Best snack?", 10, 15), T0).state();

    // Early tick does nothing.
    assertThat(game.onTick(state, T0.plusSeconds(9)).state().phase()).isEqualTo(Phase.SUBMITTING);

    state = game.onInput(state, submit(alice, "Pretzels"), T0.plusSeconds(2)).state();
    state = game.onInput(state, submit(bob, "Popcorn"), T0.plusSeconds(3)).state();
    assertThat(state.phase()).isEqualTo(Phase.VOTING);

    JsonNode view = game.view(state, Viewer.host());
    String aliceSub = findSubmissionId(view, "Pretzels");
    String bobSub = findSubmissionId(view, "Popcorn");

    // 1-1 tie: both Alice and Bob earn 100 (1 vote) + 200 (winner bonus) = 300.
    state = game.onInput(state, vote(alice, bobSub), T0.plusSeconds(5)).state();
    RoomTransition<PromptState> reveal =
        game.onInput(state, vote(bob, aliceSub), T0.plusSeconds(6));

    assertThat(reveal.state().phase()).isEqualTo(Phase.REVEAL);
    assertThat(reveal.state().winners()).containsExactlyInAnyOrder(aliceSub, bobSub);
    assertThat(reveal.pointsAwarded()).isEqualTo(Map.of(alice.id(), 300L, bob.id(), 300L));
  }

  @Test
  void supportsHostModerationHidingSubmissionAndClearingVotesForIt() {
    PromptState state = game.initialState(roomId, T0).state();
    state = game.onJoin(state, alice, T0).state();
    state = game.onJoin(state, bob, T0).state();
    state = game.onJoin(state, carol, T0).state();
    state = game.onInput(state, startRound("Movie title?"), T0).state();
    state = game.onInput(state, submit(alice, "Answer A"), T0.plusSeconds(1)).state();
    state = game.onInput(state, submit(bob, "Answer B"), T0.plusSeconds(2)).state();
    state = game.onInput(state, submit(carol, "Answer C"), T0.plusSeconds(3)).state();

    JsonNode hostView = game.view(state, Viewer.host());
    String aliceSub = findSubmissionId(hostView, "Answer A");
    String bobSub = findSubmissionId(hostView, "Answer B");

    // Bob votes for Alice's answer, then host hides Alice's answer.
    state = game.onInput(state, vote(bob, aliceSub), T0.plusSeconds(4)).state();
    state =
        game.onInput(
                state,
                new RoomInput(
                    UUID.randomUUID(),
                    Viewer.host(),
                    "moderate",
                    json.valueToTree(Map.of("submissionId", aliceSub, "hidden", true)),
                    T0.plusSeconds(5)),
                T0.plusSeconds(5))
            .state();

    assertThat(state.phase()).isEqualTo(Phase.VOTING);
    assertThat(state.votes()).doesNotContainKey(bob.id());
    assertThat(game.view(state, Viewer.player(carol.id())).toString()).doesNotContain("Answer A");

    // Voting for the hidden submission is rejected.
    PromptState moderatedState = state;
    assertThatThrownBy(() -> game.onInput(moderatedState, vote(carol, aliceSub), T0.plusSeconds(6)))
        .isInstanceOf(RoomInputException.class);

    // Tick at deadline closes voting and reveals remaining visible answers only.
    RoomTransition<PromptState> ticked = game.onTick(state, state.deadline());
    assertThat(ticked.state().phase()).isEqualTo(Phase.REVEAL);
    assertThat(game.view(ticked.state(), Viewer.host()).toString())
        .contains("Answer B")
        .contains("Answer C")
        .doesNotContain("Answer A");
    assertThat(bobSub).isNotBlank();
  }

  private RoomInput startRound(String prompt) {
    return new RoomInput(
        UUID.randomUUID(),
        Viewer.host(),
        "start_round",
        json.valueToTree(Map.of("prompt", prompt)),
        T0);
  }

  private RoomInput startRound(String prompt, int submitSeconds, int voteSeconds) {
    return new RoomInput(
        UUID.randomUUID(),
        Viewer.host(),
        "start_round",
        json.valueToTree(
            Map.of("prompt", prompt, "submitSeconds", submitSeconds, "voteSeconds", voteSeconds)),
        T0);
  }

  private RoomInput submit(Participant player, String text) {
    return new RoomInput(
        UUID.randomUUID(),
        Viewer.player(player.id()),
        "submit",
        json.valueToTree(Map.of("text", text)),
        T0);
  }

  private RoomInput vote(Participant player, String submissionId) {
    return new RoomInput(
        UUID.randomUUID(),
        Viewer.player(player.id()),
        "vote",
        json.valueToTree(Map.of("submissionId", submissionId)),
        T0);
  }

  private static String findSubmissionId(JsonNode view, String text) {
    for (JsonNode item : view.get("submissions")) {
      if (text.equals(item.get("text").stringValue())) {
        return item.get("id").stringValue();
      }
    }
    throw new AssertionError("Submission not found: " + text);
  }
}
