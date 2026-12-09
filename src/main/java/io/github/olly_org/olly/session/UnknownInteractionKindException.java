package io.github.olly_org.olly.session;

import java.util.Collection;
import java.util.stream.Collectors;

public class UnknownInteractionKindException extends RuntimeException {

  public UnknownInteractionKindException(
      InteractionKind kind, Collection<InteractionKind> available) {
    super(
        "Unknown interaction kind '"
            + kind
            + "'. Available: "
            + available.stream().map(InteractionKind::id).sorted().collect(Collectors.joining(", "))
            + ".");
  }
}
