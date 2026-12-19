package io.github.olly_org.olly.session;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/** Published once an interaction opens, so other modules can accept input without reading it. */
public record InteractionOpened(
    UUID interactionId,
    UUID sessionId,
    UUID tenantId,
    InteractionKind kind,
    Set<String> choices,
    Instant openedAt,
    String correctChoice) {
  public InteractionOpened {
    choices = Set.copyOf(choices);
  }
}
