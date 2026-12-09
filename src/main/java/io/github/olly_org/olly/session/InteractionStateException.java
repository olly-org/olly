package io.github.olly_org.olly.session;

/** The interaction, or the session it belongs to, is not in a state that allows the change. */
public class InteractionStateException extends RuntimeException {

  public InteractionStateException(String message) {
    super(message);
  }
}
