package io.github.olly_org.olly.room.web;

import jakarta.validation.constraints.NotBlank;

record JoinRoomRequest(@NotBlank String joinCode, @NotBlank String displayName) {}
