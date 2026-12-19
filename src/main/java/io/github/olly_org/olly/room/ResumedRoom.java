package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Returned when a host or participant reconnects with their token. */
public record ResumedRoom(
    UUID roomId,
    UUID sessionId,
    Viewer viewer,
    UUID participantId,
    String displayName,
    long version,
    Instant nextDeadline,
    JsonNode view) {}
