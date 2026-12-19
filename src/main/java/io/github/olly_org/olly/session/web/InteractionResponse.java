package io.github.olly_org.olly.session.web;

import com.fasterxml.jackson.annotation.JsonRawValue;
import io.github.olly_org.olly.session.Interaction;
import java.time.Instant;
import java.util.UUID;

record InteractionResponse(
    UUID id,
    UUID sessionId,
    String kind,
    Interaction.State state,
    @JsonRawValue String definition,
    Instant createdAt,
    Instant openedAt,
    Instant closedAt) {

  static InteractionResponse from(Interaction interaction, String publicDefinition) {
    return new InteractionResponse(
        interaction.getId(),
        interaction.getSessionId(),
        interaction.getKind().id(),
        interaction.getState(),
        publicDefinition,
        interaction.getCreatedAt(),
        interaction.getOpenedAt(),
        interaction.getClosedAt());
  }
}
