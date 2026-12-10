package io.github.olly_org.olly.session;

import java.util.UUID;

/** Published once an interaction closes. */
public record InteractionClosed(UUID interactionId) {}
