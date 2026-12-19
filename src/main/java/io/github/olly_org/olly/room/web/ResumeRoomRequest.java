package io.github.olly_org.olly.room.web;

import jakarta.validation.constraints.NotBlank;

record ResumeRoomRequest(@NotBlank String token) {}
