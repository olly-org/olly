package io.github.olly_org.olly.identity;

import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.Anonymous;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Issues and atomically consumes short-lived single-use WebSocket tickets. Tickets are stored only
 * by SHA-256 digest and bind the verified tenant and target room so raw WebSocket handshakes can
 * authenticate in their first {@code hello} frame without putting credentials in the URL.
 */
@Service
public class WsTicketService {
  public static final String TICKET_PREFIX = "wst_";

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
  private static final HexFormat HEX = HexFormat.of();
  private static final int TICKET_RANDOM_BYTES = 32;

  private final ConcurrentHashMap<String, StoredTicket> tickets = new ConcurrentHashMap<>();
  private final TenantContext tenants;
  private final CurrentPrincipal principals;
  private final Clock clock;
  private final Duration ttl;

  @Autowired
  WsTicketService(
      OllyProperties olly, TenantContext tenants, CurrentPrincipal principals, Clock clock) {
    this(tenants, principals, clock, olly.auth().wsTicket().ttl());
  }

  WsTicketService(TenantContext tenants, CurrentPrincipal principals, Clock clock, Duration ttl) {
    this.tenants = tenants;
    this.principals = principals;
    this.clock = clock;
    this.ttl = ttl;
  }

  /**
   * Mints a single-use ticket scoped to the current authenticated tenant and {@code roomId}. {@code
   * roomToken} may be omitted when the client will supply it in the WebSocket {@code hello} frame.
   */
  public IssuedWsTicket issue(UUID roomId, String roomToken) {
    Objects.requireNonNull(roomId, "roomId must not be null");
    Instant now = clock.instant();
    pruneExpired(now);

    AuthenticatedPrincipal principal =
        principals.current().orElseGet(() -> new Anonymous(tenants.currentTenantId()));
    UUID tenantId = principal.tenantId();
    String normalizedRoomToken =
        roomToken == null || roomToken.isBlank() ? null : roomToken.strip();
    Instant expiresAt = now.plus(ttl);

    String plaintext = TICKET_PREFIX + randomToken();
    tickets.put(
        sha256(plaintext),
        new StoredTicket(tenantId, principal, roomId, normalizedRoomToken, expiresAt));
    return new IssuedWsTicket(plaintext, roomId, expiresAt);
  }

  /**
   * Atomically consumes {@code ticket} if it exists, is unexpired, and was minted for {@code
   * expectedRoomId}. Reusing a consumed ticket always returns empty.
   */
  public Optional<VerifiedWsTicket> consume(String ticket, UUID expectedRoomId) {
    if (ticket == null || ticket.isBlank() || expectedRoomId == null) {
      return Optional.empty();
    }
    String trimmed = ticket.strip();
    if (!trimmed.startsWith(TICKET_PREFIX)) {
      return Optional.empty();
    }
    StoredTicket stored = tickets.remove(sha256(trimmed));
    if (stored == null) {
      return Optional.empty();
    }
    if (!clock.instant().isBefore(stored.expiresAt())) {
      return Optional.empty();
    }
    if (!stored.roomId().equals(expectedRoomId)) {
      return Optional.empty();
    }
    return Optional.of(
        new VerifiedWsTicket(
            stored.tenantId(), stored.principal(), stored.roomId(), stored.roomToken()));
  }

  private void pruneExpired(Instant now) {
    tickets.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
  }

  private static String randomToken() {
    byte[] bytes = new byte[TICKET_RANDOM_BYTES];
    RANDOM.nextBytes(bytes);
    return BASE64.encodeToString(bytes);
  }

  private static String sha256(String value) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HEX.formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 not available", e);
    }
  }

  private record StoredTicket(
      UUID tenantId,
      AuthenticatedPrincipal principal,
      UUID roomId,
      String roomToken,
      Instant expiresAt) {}
}
