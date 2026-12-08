package io.github.olly_org.olly.session.web;

import jakarta.validation.constraints.NotBlank;

record CreateSessionRequest(@NotBlank String kind) {}
