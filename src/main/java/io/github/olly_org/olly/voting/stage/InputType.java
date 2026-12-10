package io.github.olly_org.olly.voting.stage;

import io.github.olly_org.olly.voting.ingest.InvalidVoteException;
import java.util.Set;

/** Checks a participant's input, such as a poll choice or a word. */
public interface InputType {
  /**
   * Returns the value to count for the input.
   *
   * @param choices the interaction's choices, empty for kinds with free input
   * @throws InvalidVoteException if the interaction doesn't accept the input
   */
  String accept(String input, Set<String> choices);
}
