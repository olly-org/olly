package io.github.olly_org.olly.room.web;

import jakarta.validation.constraints.NotBlank;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

record RoomInputRequest(UUID inputId, @NotBlank String kind, JsonNode payload) {}
