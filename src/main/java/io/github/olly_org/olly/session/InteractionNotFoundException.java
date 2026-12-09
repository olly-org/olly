package io.github.olly_org.olly.session;

import java.util.UUID;

public class InteractionNotFoundException extends RuntimeException {

  public InteractionNotFoundException(UUID id) {
    super("Interaction " + id + " was not found.");
  }
}
