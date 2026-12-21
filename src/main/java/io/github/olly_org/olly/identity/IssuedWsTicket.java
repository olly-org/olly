package io.github.olly_org.olly.identity;

import java.time.Instant;
import java.util.UUID;

/** Single-use short-lived WebSocket ticket returned to an authenticated caller. */
public record IssuedWsTicket(String ticket, UUID roomId, Instant expiresAt) {}
