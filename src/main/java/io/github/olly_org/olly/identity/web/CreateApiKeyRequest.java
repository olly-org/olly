package io.github.olly_org.olly.identity.web;

import jakarta.validation.constraints.NotBlank;

record CreateApiKeyRequest(@NotBlank String name) {}
