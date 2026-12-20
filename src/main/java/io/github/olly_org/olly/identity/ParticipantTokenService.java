package io.github.olly_org.olly.identity;

import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.OllyProperties.AuthSettings.ParticipantJwtSettings;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ParticipantPrincipal;
import io.github.olly_org.olly.identity.security.JwtCodec;
import io.github.olly_org.olly.identity.security.JwtCodec.VerifiedJwt;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Issues and verifies short-lived HS256 participant JWTs scoped to the active tenant. When no
 * signing secret is configured, generates an ephemeral startup key and logs a warning.
 */
@Service
public class ParticipantTokenService {
  static final String ISSUER = "olly";
  static final String TOKEN_TYPE = "participant";

  private static final Logger logger = LoggerFactory.getLogger(ParticipantTokenService.class);
  private static final SecureRandom RANDOM = new SecureRandom();

  private final ParticipantJwtSettings settings;
  private final TenantContext context;
  private final TenantService tenants;
  private final Clock clock;
  private final JwtCodec jwt;
  private final byte[] signingKey;

  ParticipantTokenService(
      OllyProperties olly,
      TenantContext context,
      TenantService tenants,
      Clock clock,
      JsonMapper json) {
    this.settings = olly.auth().participantJwt();
    this.context = context;
    this.tenants = tenants;
    this.clock = clock;
    this.jwt = new JwtCodec(json);
    this.signingKey = resolveKey(settings);
  }

  /**
   * Mints a signed participant JWT for the current tenant. Generates a new participant id when
   * {@code participantId} is {@code null}.
   */
  public IssuedParticipantToken issue(UUID participantId) {
    if (!settings.enabled()) {
      throw new AuthenticationMethodDisabledException("Participant JWT authentication is disabled");
    }
    UUID tenantId = context.currentTenantId();
    tenants.find(tenantId).orElseThrow(() -> new TenantNotFoundException(tenantId));
    UUID resolvedParticipant = participantId != null ? participantId : Ids.newId();
    Instant now = clock.instant();
    Instant expiresAt = now.plus(settings.ttl());
    Map<String, Object> claims =
        Map.of(
            "iss", ISSUER,
            "typ", TOKEN_TYPE,
            "sub", resolvedParticipant.toString(),
            "tenant_id", tenantId.toString(),
            "iat", now.getEpochSecond(),
            "exp", expiresAt.getEpochSecond());
    String token = jwt.signHs256(claims, signingKey);
    return new IssuedParticipantToken(resolvedParticipant, tenantId, token, expiresAt);
  }

  /** Verifies a participant JWT and returns its tenant-scoped principal, or empty if invalid. */
  public Optional<ParticipantPrincipal> verify(String token) {
    if (!settings.enabled()) {
      return Optional.empty();
    }
    Optional<VerifiedJwt> verified = jwt.verifyHs256(token, signingKey, clock.instant());
    if (verified.isEmpty()) {
      return Optional.empty();
    }
    VerifiedJwt parsed = verified.get();
    if (!ISSUER.equals(parsed.stringClaim("iss").orElse(null))
        || !TOKEN_TYPE.equals(parsed.stringClaim("typ").orElse(null))) {
      return Optional.empty();
    }
    UUID participantId = parseUuid(parsed.stringClaim("sub").orElse(null));
    UUID tenantId = parseUuid(parsed.stringClaim("tenant_id").orElse(null));
    if (participantId == null || tenantId == null || tenants.find(tenantId).isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(new ParticipantPrincipal(tenantId, participantId));
  }

  private static byte[] resolveKey(ParticipantJwtSettings settings) {
    if (!settings.secret().isBlank()) {
      return settings.secret().getBytes(StandardCharsets.UTF_8);
    }
    byte[] ephemeral = new byte[32];
    RANDOM.nextBytes(ephemeral);
    if (settings.enabled()) {
      logger.warn(
          "Using an ephemeral participant JWT signing key; set olly.auth.participant-jwt.secret so"
              + " participant tokens survive restarts");
    }
    return ephemeral;
  }

  private static UUID parseUuid(String raw) {
    if (raw == null) {
      return null;
    }
    try {
      return UUID.fromString(raw);
    } catch (IllegalArgumentException e) {
      return null;
    }
  }
}
