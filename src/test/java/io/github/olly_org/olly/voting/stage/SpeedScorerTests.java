package io.github.olly_org.olly.voting.stage;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.voting.ingest.Vote;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SpeedScorerTests {
  private final SpeedScorer scorer = new SpeedScorer();
  private final Instant opened = Instant.parse("2026-12-10T12:00:00Z");
  private final Instant closed = opened.plusSeconds(10);
  private final ResolutionContext context = new ResolutionContext(opened, closed, "2");
  private final Outcome outcome = new Outcome(List.of("2"));

  @Test
  void awardsMorePointsForFasterCorrectServerReceiveTime() {
    UUID fast = UUID.randomUUID();
    UUID mid = UUID.randomUUID();
    UUID slow = UUID.randomUUID();
    UUID wrong = UUID.randomUUID();
    Map<UUID, Vote> votes =
        Map.of(
            fast, vote(fast, "2", opened),
            mid, vote(mid, "2", opened.plusSeconds(5)),
            slow, vote(slow, "2", closed),
            wrong, vote(wrong, "1", opened));

    Map<UUID, Long> points = scorer.score(votes, outcome, context);

    assertThat(points)
        .containsEntry(fast, 1000L)
        .containsEntry(mid, 750L)
        .containsEntry(slow, 500L);
    assertThat(points).doesNotContainKey(wrong);
  }

  @Test
  void clampsReceiveTimesOutsideTheWindowAndHandlesZeroDuration() {
    UUID early = UUID.randomUUID();
    UUID late = UUID.randomUUID();
    Map<UUID, Vote> votes =
        Map.of(
            early, vote(early, "2", opened.minusSeconds(1)),
            late, vote(late, "2", closed.plusSeconds(1)));

    assertThat(scorer.score(votes, outcome, context))
        .containsEntry(early, 1000L)
        .containsEntry(late, 500L);
    assertThat(scorer.score(votes, outcome, new ResolutionContext(opened, opened, "2")))
        .containsEntry(early, 1000L)
        .containsEntry(late, 1000L);
  }

  @Test
  void awardsNothingWhenOutcomeHasNoWinner() {
    UUID player = UUID.randomUUID();
    assertThat(
            scorer.score(
                Map.of(player, vote(player, "2", opened)), new Outcome(List.of()), context))
        .isEmpty();
  }

  private static Vote vote(UUID participant, String choice, Instant receivedAt) {
    return new Vote(
        UUID.randomUUID(),
        UUID.randomUUID(),
        InteractionKind.QUIZ,
        participant,
        choice,
        receivedAt);
  }
}
