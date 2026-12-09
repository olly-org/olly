package io.github.olly_org.olly.voting.ingest;

import java.util.UUID;

/** The interaction doesn't exist, isn't open yet, or has closed. */
public class InteractionNotOpenException extends RuntimeException {

  public InteractionNotOpenException(UUID interactionId) {
    super("Interaction " + interactionId + " isn't open for votes.");
  }
}
