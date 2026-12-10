package io.github.olly_org.olly.voting.ingest;

import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.session.InteractionClosed;
import io.github.olly_org.olly.session.InteractionOpened;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;

/**
 * Checks votes and appends them to the {@link VoteLog}. Open interactions are tracked from session
 * events, so accepting a vote doesn't read the database.
 */
@Service
public class VoteService {
  private final Map<UUID, OpenInteraction> open = new ConcurrentHashMap<>();
  private final VoteLog log;
  private final TenantContext tenants;
  private final Clock clock;

  VoteService(VoteLog log, TenantContext tenants, Clock clock) {
    this.log = log;
    this.tenants = tenants;
    this.clock = clock;
  }

  /**
   * Accepts a participant's vote. Sending the same vote id again while the interaction is open has
   * no further effect, so clients can safely retry.
   *
   * @throws InteractionNotOpenException if the interaction isn't open
   * @throws InvalidVoteException if the interaction doesn't offer the choice
   */
  public void cast(UUID interactionId, UUID voteId, UUID participantId, String choice) {
    Vote vote = new Vote(voteId, interactionId, participantId, choice, clock.instant());
    OpenInteraction interaction = open.get(interactionId);
    if (interaction == null || !interaction.tenantId().equals(tenants.currentTenantId())) {
      throw new InteractionNotOpenException(interactionId);
    }
    if (!interaction.choices().contains(choice)) {
      throw new InvalidVoteException(
          "Choice '" + choice + "' isn't offered by interaction " + interactionId + ".");
    }
    if (!interaction.voteIds().add(voteId)) {
      return;
    }
    try {
      log.append(vote);
    } catch (RuntimeException e) {
      interaction.voteIds().remove(voteId);
      throw e;
    }
  }

  @ApplicationModuleListener
  void on(InteractionOpened event) {
    open.putIfAbsent(
        event.interactionId(),
        new OpenInteraction(event.tenantId(), event.choices(), ConcurrentHashMap.newKeySet()));
  }

  @ApplicationModuleListener
  void on(InteractionClosed event) {
    open.remove(event.interactionId());
  }

  private record OpenInteraction(UUID tenantId, Set<String> choices, Set<UUID> voteIds) {}
}
