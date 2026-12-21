package io.github.olly_org.olly.voting.ingest;

import java.util.UUID;

/** Raised when a participant JWT tries to cast a vote under a different participant id. */
public class ParticipantMismatchException extends RuntimeException {
  public ParticipantMismatchException(
      UUID authenticatedParticipantId, UUID requestedParticipantId) {
    super(
        "Authenticated participant "
            + authenticatedParticipantId
            + " cannot vote as participant "
            + requestedParticipantId
            + ".");
  }
}
