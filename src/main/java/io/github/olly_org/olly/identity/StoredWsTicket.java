package io.github.olly_org.olly.identity;

import java.time.Instant;
import java.util.UUID;

record StoredWsTicket(
    UUID tenantId,
    AuthenticatedPrincipal principal,
    UUID roomId,
    String roomToken,
    Instant expiresAt) {}
