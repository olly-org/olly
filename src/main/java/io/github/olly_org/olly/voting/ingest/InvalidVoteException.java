package io.github.olly_org.olly.voting.ingest;

/** The vote doesn't fit the interaction, such as a choice it doesn't offer. */
public class InvalidVoteException extends RuntimeException {

  public InvalidVoteException(String message) {
    super(message);
  }
}
