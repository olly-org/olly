package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** One viewer's projection of a room at a specific snapshot version. */
public record RoomViewSnapshot(UUID roomId, long version, Instant nextDeadline, JsonNode view) {}
