package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Returned once when a participant joins a room, carrying their secret resume token. */
public record JoinedRoom(
    UUID roomId,
    UUID sessionId,
    UUID participantId,
    String displayName,
    String resumeToken,
    long version,
    Instant nextDeadline,
    JsonNode view) {}
