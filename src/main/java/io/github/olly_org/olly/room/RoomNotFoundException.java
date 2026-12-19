package io.github.olly_org.olly.room;

import java.util.UUID;

/** Thrown when a room doesn't exist in the current tenant. */
public class RoomNotFoundException extends RuntimeException {
  public RoomNotFoundException(UUID id) {
    super("Room " + id + " was not found.");
  }

  public RoomNotFoundException(String message) {
    super(message);
  }
}
