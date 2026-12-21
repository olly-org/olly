package io.github.olly_org.olly.voting.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ParticipantPrincipal;
import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.session.InteractionClosed;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.voting.stage.Recipes;
import io.github.olly_org.olly.voting.stage.TestRecipes;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class VoteServiceTests {
  private static final Instant NOW = Instant.parse("2026-12-09T12:00:00Z");
  private static final UUID SESSION = UUID.randomUUID();
  private static final UUID INTERACTION = UUID.randomUUID();
  private static final Recipes RECIPES = TestRecipes.builtIn();

  private final List<Vote> appended = new CopyOnWriteArrayList<>();
  private final UUID participant = UUID.randomUUID();
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private VoteService votes;

  @BeforeEach
  void setUp() {
    VoteLog log = new InMemoryVoteLog();
    log.subscribe(appended::add);
    votes = service(log);
    votes.on(
        new InteractionOpened(
            INTERACTION,
            SESSION,
            TenantContext.DEFAULT_TENANT_ID,
            InteractionKind.POLL,
            Set.of("1", "2"),
            NOW,
            null));
  }

  @Test
  void appendsAVoteWithTheTimeItWasReceived() {
    UUID voteId = UUID.randomUUID();

    votes.cast(INTERACTION, voteId, participant, "2");

    assertThat(appended)
        .containsExactly(
            new Vote(voteId, INTERACTION, InteractionKind.POLL, participant, "2", NOW));
  }

  @Test
  void appendsAResentVoteOnce() {
    UUID voteId = UUID.randomUUID();

    votes.cast(INTERACTION, voteId, participant, "1");
    votes.cast(INTERACTION, voteId, participant, "1");

    assertThat(appended).hasSize(1);
  }

  @Test
  void appendsEachNewVoteFromTheSameParticipant() {
    votes.cast(INTERACTION, UUID.randomUUID(), participant, "1");
    votes.cast(INTERACTION, UUID.randomUUID(), participant, "2");

    assertThat(appended).extracting(Vote::choice).containsExactly("1", "2");
  }

  @Test
  void rejectsChoicesTheInteractionDoesNotOffer() {
    assertThatThrownBy(() -> votes.cast(INTERACTION, UUID.randomUUID(), participant, "3"))
        .isInstanceOf(InvalidVoteException.class)
        .hasMessageContaining("Choice '3'");
    assertThat(appended).isEmpty();
  }

  @Test
  void rejectsVotesForInteractionsThatAreNotOpen() {
    UUID unknown = UUID.randomUUID();
    votes.on(new InteractionClosed(INTERACTION, TenantContext.DEFAULT_TENANT_ID, Instant.now()));

    assertThatThrownBy(() -> votes.cast(INTERACTION, UUID.randomUUID(), participant, "1"))
        .isInstanceOf(InteractionNotOpenException.class);
    assertThatThrownBy(() -> votes.cast(unknown, UUID.randomUUID(), participant, "1"))
        .isInstanceOf(InteractionNotOpenException.class);
    assertThat(appended).isEmpty();
  }

  @Test
  void rejectsVotesForAnotherTenantsInteraction() {
    UUID other = UUID.randomUUID();
    votes.on(
        new InteractionOpened(
            other, SESSION, UUID.randomUUID(), InteractionKind.POLL, Set.of("1"), NOW, null));

    assertThatThrownBy(() -> votes.cast(other, UUID.randomUUID(), participant, "1"))
        .isInstanceOf(InteractionNotOpenException.class);
  }

  @Test
  void acceptsARetryAfterTheLogFailedToAppend() {
    List<Vote> stored = new CopyOnWriteArrayList<>();
    VoteService failingOnce = service(new FailingOnceVoteLog(stored));
    failingOnce.on(
        new InteractionOpened(
            INTERACTION,
            SESSION,
            TenantContext.DEFAULT_TENANT_ID,
            InteractionKind.POLL,
            Set.of("1"),
            NOW,
            null));
    UUID voteId = UUID.randomUUID();

    assertThatThrownBy(() -> failingOnce.cast(INTERACTION, voteId, participant, "1"))
        .isInstanceOf(IllegalStateException.class);
    failingOnce.cast(INTERACTION, voteId, participant, "1");

    assertThat(stored).extracting(Vote::voteId).containsExactly(voteId);
  }

  private VoteService service(VoteLog log) {
    return new VoteService(
        log,
        RECIPES,
        () -> TenantContext.DEFAULT_TENANT_ID,
        Clock.fixed(NOW, ZoneOffset.UTC),
        meters);
  }

  @Test
  void countsAcceptedAndRejectedVotes() {
    UUID voteId = UUID.randomUUID();
    votes.cast(INTERACTION, voteId, participant, "1");
    votes.cast(INTERACTION, voteId, participant, "1");
    votes.cast(INTERACTION, UUID.randomUUID(), participant, "2");
    assertThatThrownBy(() -> votes.cast(INTERACTION, UUID.randomUUID(), participant, "9"))
        .isInstanceOf(InvalidVoteException.class);
    assertThatThrownBy(() -> votes.cast(UUID.randomUUID(), UUID.randomUUID(), participant, "1"))
        .isInstanceOf(InteractionNotOpenException.class);

    assertThat(meters.get("olly.votes.accepted").counter().count()).isEqualTo(2);
    assertThat(meters.get("olly.votes.rejected").tag("reason", "invalid").counter().count())
        .isEqualTo(1);
    assertThat(meters.get("olly.votes.rejected").tag("reason", "not_open").counter().count())
        .isEqualTo(1);
  }

  @Test
  void ignoresKindsWithoutARecipe() {
    UUID other = UUID.randomUUID();
    votes.on(
        new InteractionOpened(
            other,
            SESSION,
            TenantContext.DEFAULT_TENANT_ID,
            new InteractionKind("acme.bingo"),
            Set.of("1"),
            NOW,
            null));

    assertThatThrownBy(() -> votes.cast(other, UUID.randomUUID(), participant, "1"))
        .isInstanceOf(InteractionNotOpenException.class);
  }

  @Test
  void rejectsVoteWhenParticipantPrincipalMismatchesRequestedParticipant() {
    UUID authenticatedId = UUID.randomUUID();
    UUID otherId = UUID.randomUUID();
    VoteLog log = new InMemoryVoteLog();
    List<Vote> recorded = new CopyOnWriteArrayList<>();
    log.subscribe(recorded::add);
    VoteService bound =
        new VoteService(
            log,
            RECIPES,
            () -> TenantContext.DEFAULT_TENANT_ID,
            () ->
                Optional.of(
                    new ParticipantPrincipal(TenantContext.DEFAULT_TENANT_ID, authenticatedId)),
            Clock.fixed(NOW, ZoneOffset.UTC),
            meters);
    bound.on(
        new InteractionOpened(
            INTERACTION,
            SESSION,
            TenantContext.DEFAULT_TENANT_ID,
            InteractionKind.POLL,
            Set.of("1", "2"),
            NOW,
            null));

    assertThatThrownBy(() -> bound.cast(INTERACTION, UUID.randomUUID(), otherId, "1"))
        .isInstanceOf(ParticipantMismatchException.class);
    assertThat(recorded).isEmpty();

    bound.cast(INTERACTION, UUID.randomUUID(), authenticatedId, "1");
    assertThat(recorded).hasSize(1);
  }

  private static final class FailingOnceVoteLog implements VoteLog {
    private final List<Vote> stored;
    private boolean failed;

    FailingOnceVoteLog(List<Vote> stored) {
      this.stored = stored;
    }

    @Override
    public void append(Vote vote) {
      if (!failed) {
        failed = true;
        throw new IllegalStateException("log unavailable");
      }
      stored.add(vote);
    }

    @Override
    public Subscription subscribe(Consumer<Vote> consumer) {
      throw new UnsupportedOperationException();
    }
  }
}
