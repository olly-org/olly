package io.github.olly_org.olly.room;

import io.github.olly_org.olly.session.SessionKind;
import java.util.Collection;
import java.util.stream.Collectors;

/** Thrown when a room is requested for a session kind with no registered {@link RoomGame}. */
public class UnknownRoomGameException extends RuntimeException {
  public UnknownRoomGameException(SessionKind kind, Collection<SessionKind> available) {
    super(
        available.isEmpty()
            ? "No room game is registered for session kind '" + kind + "'."
            : "No room game is registered for session kind '"
                + kind
                + "'. Available: "
                + available.stream().map(SessionKind::id).sorted().collect(Collectors.joining(", "))
                + ".");
  }
}
