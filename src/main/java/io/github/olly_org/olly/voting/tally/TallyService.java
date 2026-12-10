package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.session.InteractionNotFoundException;
import io.github.olly_org.olly.session.InteractionService;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

/** Reads live tallies for the current tenant. */
@Service
public class TallyService {
  private final TallyView view;
  private final TallyFeed feed;
  private final InteractionService interactions;

  TallyService(TallyView view, TallyFeed feed, InteractionService interactions) {
    this.view = view;
    this.feed = feed;
    this.interactions = interactions;
  }

  /**
   * Returns the newest snapshot of the current tenant's interaction, or empty if the interaction
   * isn't found or hasn't been opened yet.
   */
  public Optional<TallySnapshot> latest(UUID interactionId) {
    return interactions.find(interactionId).flatMap(_ -> view.latest(interactionId));
  }

  /**
   * Streams the current tenant's interaction: the newest snapshot right away if there is one, then
   * each newer one. A subscriber that falls behind skips to the newest snapshot.
   *
   * @throws InteractionNotFoundException if the interaction isn't found
   */
  public Flux<TallySnapshot> updates(UUID interactionId) {
    if (interactions.find(interactionId).isEmpty()) {
      throw new InteractionNotFoundException(interactionId);
    }
    return feed.follow(interactionId);
  }
}
