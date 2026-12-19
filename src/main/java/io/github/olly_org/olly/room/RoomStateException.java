package io.github.olly_org.olly.room;

/** Thrown when an operation conflicts with the room or session lifecycle state. */
public class RoomStateException extends RuntimeException {
  public RoomStateException(String message) {
    super(message);
  }
}
