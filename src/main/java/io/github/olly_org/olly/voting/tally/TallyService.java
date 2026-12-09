package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.session.InteractionService;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Reads live tallies for the current tenant. */
@Service
public class TallyService {
  private final TallyView view;
  private final InteractionService interactions;

  TallyService(TallyView view, InteractionService interactions) {
    this.view = view;
    this.interactions = interactions;
  }

  /**
   * Returns the newest snapshot of the current tenant's interaction, or empty if the interaction
   * isn't found or hasn't been opened yet.
   */
  public Optional<TallySnapshot> latest(UUID interactionId) {
    return interactions.find(interactionId).flatMap(_ -> view.latest(interactionId));
  }
}
