package io.github.olly_org.olly.session;

import java.util.Set;
import java.util.UUID;

/** Published once an interaction opens, so other modules can accept input without reading it. */
public record InteractionOpened(
    UUID interactionId, UUID tenantId, InteractionKind kind, Set<String> choices) {
  public InteractionOpened {
    choices = Set.copyOf(choices);
  }
}
