package io.github.olly_org.olly.session.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.JsonNode;

record CreateInteractionRequest(@NotBlank String kind, @NotNull JsonNode definition) {}
