package io.github.olly_org.olly.identity;

import java.util.UUID;

/** Verified, consumed WebSocket ticket binding a connection to a verified tenant and room. */
public record VerifiedWsTicket(
    UUID tenantId, AuthenticatedPrincipal principal, UUID roomId, String roomToken) {}
