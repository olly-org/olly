package io.github.olly_org.olly.voting.ingest;

import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ParticipantPrincipal;
import io.github.olly_org.olly.identity.CurrentPrincipal;
import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.session.InteractionClosed;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.voting.stage.InputType;
import io.github.olly_org.olly.voting.stage.Recipe;
import io.github.olly_org.olly.voting.stage.Recipes;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;

/**
 * Checks votes with their kind's {@link InputType} and appends them to the {@link VoteLog}. Open
 * interactions are tracked from session events, so accepting a vote doesn't read the database.
 */
@Service
public class VoteService {
  private static final Logger logger = LoggerFactory.getLogger(VoteService.class);

  private final Map<UUID, OpenInteraction> open = new ConcurrentHashMap<>();
  private final VoteLog log;
  private final Recipes recipes;
  private final TenantContext tenants;
  private final CurrentPrincipal principals;
  private final Clock clock;
  private final Counter accepted;
  private final Counter notOpen;
  private final Counter invalid;

  @Autowired
  VoteService(
      VoteLog log,
      Recipes recipes,
      TenantContext tenants,
      CurrentPrincipal principals,
      Clock clock,
      MeterRegistry meters) {
    this.log = log;
    this.recipes = recipes;
    this.tenants = tenants;
    this.principals = principals;
    this.clock = clock;
    this.accepted =
        Counter.builder("olly.votes.accepted")
            .description("Votes appended to the vote log")
            .register(meters);
    this.notOpen = rejected(meters, "not_open");
    this.invalid = rejected(meters, "invalid");
  }

  VoteService(
      VoteLog log, Recipes recipes, TenantContext tenants, Clock clock, MeterRegistry meters) {
    this(log, recipes, tenants, Optional::empty, clock, meters);
  }

  private static Counter rejected(MeterRegistry meters, String reason) {
    return Counter.builder("olly.votes.rejected")
        .description("Votes refused, by reason")
        .tag("reason", reason)
        .register(meters);
  }

  /**
   * Accepts a participant's vote. Sending the same vote id again while the interaction is open has
   * no further effect, so clients can safely retry.
   *
   * @throws ParticipantMismatchException if a participant JWT votes as another participant
   * @throws InteractionNotOpenException if the interaction isn't open
   * @throws InvalidVoteException if the interaction doesn't accept the choice
   */
  public void cast(UUID interactionId, UUID voteId, UUID participantId, String choice) {
    if (principals.current().orElse(null) instanceof ParticipantPrincipal authenticated
        && !authenticated.participantId().equals(participantId)) {
      throw new ParticipantMismatchException(authenticated.participantId(), participantId);
    }
    Instant receivedAt = clock.instant();
    OpenInteraction interaction = open.get(interactionId);
    if (interaction == null || !interaction.tenantId().equals(tenants.currentTenantId())) {
      notOpen.increment();
      throw new InteractionNotOpenException(interactionId);
    }
    String value;
    try {
      value = interaction.input().accept(choice, interaction.choices());
    } catch (InvalidVoteException e) {
      invalid.increment();
      throw e;
    }
    if (!interaction.voteIds().add(voteId)) {
      return;
    }
    try {
      log.append(
          new Vote(voteId, interactionId, interaction.kind(), participantId, value, receivedAt));
    } catch (RuntimeException e) {
      interaction.voteIds().remove(voteId);
      throw e;
    }
    accepted.increment();
  }

  @ApplicationModuleListener
  void on(InteractionOpened event) {
    Optional<Recipe> recipe = recipes.find(event.kind());
    if (recipe.isEmpty()) {
      logger.warn(
          "No recipe for interaction kind '{}', so interaction {} won't accept votes.",
          event.kind(),
          event.interactionId());
      return;
    }
    open.putIfAbsent(
        event.interactionId(),
        new OpenInteraction(
            event.tenantId(),
            event.kind(),
            recipe.get().input(),
            event.choices(),
            ConcurrentHashMap.newKeySet()));
  }

  @ApplicationModuleListener
  void on(InteractionClosed event) {
    open.remove(event.interactionId());
  }

  private record OpenInteraction(
      UUID tenantId,
      InteractionKind kind,
      InputType input,
      Set<String> choices,
      Set<UUID> voteIds) {}
}
