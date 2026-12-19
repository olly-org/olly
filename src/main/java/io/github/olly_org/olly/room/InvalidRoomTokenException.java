package io.github.olly_org.olly.room;

/** Thrown when a host or participant resume token is missing or invalid for the room. */
public class InvalidRoomTokenException extends RuntimeException {
  public InvalidRoomTokenException(String message) {
    super(message);
  }
}
