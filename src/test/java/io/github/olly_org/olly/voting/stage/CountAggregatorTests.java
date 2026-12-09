package io.github.olly_org.olly.voting.stage;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.voting.ingest.Vote;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CountAggregatorTests {
  private final Aggregate aggregate = new CountAggregator().start();
  private final UUID alice = UUID.randomUUID();
  private final UUID bob = UUID.randomUUID();

  @Test
  void countsEachParticipantsLatestVoteOnce() {
    assertThat(aggregate.apply(vote(alice, "1"))).isTrue();
    assertThat(aggregate.apply(vote(bob, "1"))).isTrue();
    assertThat(aggregate.apply(vote(alice, "2"))).isTrue();
    assertThat(aggregate.apply(vote(alice, "2"))).isFalse();

    assertThat(aggregate.counts()).isEqualTo(Map.of("1", 1L, "2", 1L));
  }

  @Test
  void keepsTheVoteThatCountsForEachParticipant() {
    aggregate.apply(vote(alice, "1"));
    Vote latest = vote(alice, "2");
    aggregate.apply(latest);

    assertThat(aggregate.votes()).isEqualTo(Map.of(alice, latest));
  }

  @Test
  void startsEmpty() {
    assertThat(aggregate.counts()).isEmpty();
    assertThat(aggregate.votes()).isEmpty();
  }

  private static Vote vote(UUID participant, String choice) {
    return new Vote(
        UUID.randomUUID(),
        UUID.randomUUID(),
        InteractionKind.POLL,
        participant,
        choice,
        Instant.now());
  }
}
