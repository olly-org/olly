package io.github.olly_org.olly.room;

/** Thrown when a join or input violates the room game's rules. */
public class RoomInputException extends RuntimeException {
  public RoomInputException(String message) {
    super(message);
  }
}
