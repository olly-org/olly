package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** A player who has joined a room. */
public record Participant(UUID id, String displayName, Instant joinedAt) {
  public static final int MAX_DISPLAY_NAME_LENGTH = 40;

  public Participant {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(joinedAt, "joinedAt");
    if (displayName == null || displayName.isBlank()) {
      throw new IllegalArgumentException("Display name must not be blank.");
    }
    displayName = displayName.strip();
    if (displayName.length() > MAX_DISPLAY_NAME_LENGTH) {
      throw new IllegalArgumentException(
          "Display name can be at most " + MAX_DISPLAY_NAME_LENGTH + " characters.");
    }
  }
}
