package io.github.olly_org.olly.identity.security;

import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.OllyProperties.AuthSettings.ExternalJwtSettings;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ExternalPrincipal;
import io.github.olly_org.olly.identity.Tenant;
import io.github.olly_org.olly.identity.TenantService;
import io.github.olly_org.olly.identity.security.JwtCodec.VerifiedJwt;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Verifies externally signed HS256 JWTs and resolves their tenant claim (UUID or slug) against
 * existing tenants in {@link TenantService}. Unknown tenants are always rejected.
 */
@Component
class ExternalJwtVerifier {
  private final ExternalJwtSettings settings;
  private final TenantService tenants;
  private final Clock clock;
  private final JwtCodec jwt;
  private final byte[] hmacSecret;

  ExternalJwtVerifier(OllyProperties olly, TenantService tenants, Clock clock, JsonMapper json) {
    this.settings = olly.auth().externalJwt();
    this.tenants = tenants;
    this.clock = clock;
    this.jwt = new JwtCodec(json);
    this.hmacSecret = settings.hmacSecret().getBytes(StandardCharsets.UTF_8);
  }

  Optional<ExternalPrincipal> verify(String token) {
    if (!settings.enabled()) {
      return Optional.empty();
    }
    Optional<VerifiedJwt> verified = jwt.verifyHs256(token, hmacSecret, clock.instant());
    if (verified.isEmpty()) {
      return Optional.empty();
    }
    VerifiedJwt parsed = verified.get();
    String issuer = parsed.stringClaim("iss").orElse(null);
    if (!settings.issuer().equals(issuer)) {
      return Optional.empty();
    }
    String subject = parsed.stringClaim("sub").orElse(null);
    String tenantClaim = parsed.stringClaim(settings.tenantClaim()).orElse(null);
    if (subject == null || tenantClaim == null) {
      return Optional.empty();
    }
    return resolveTenant(tenantClaim)
        .map(tenant -> new ExternalPrincipal(tenant.getId(), subject, issuer));
  }

  private Optional<Tenant> resolveTenant(String rawClaim) {
    String trimmed = rawClaim.strip();
    try {
      UUID id = UUID.fromString(trimmed);
      return tenants.find(id);
    } catch (IllegalArgumentException notUuid) {
      return tenants.findBySlug(trimmed);
    }
  }
}
