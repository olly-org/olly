package io.github.olly_org.olly.integration.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import java.util.List;

record CreateWebhookRequest(
    @NotBlank String url, String description, @NotEmpty List<String> eventTypes) {}
