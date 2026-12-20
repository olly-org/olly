package io.github.olly_org.olly.identity;

import io.github.olly_org.olly.Ids;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Manages tenant-scoped API keys. Keys carry a visible {@value #KEY_PREFIX} prefix, are returned in
 * plaintext once on creation, and are persisted only as SHA-256 digests.
 */
@Service
public class ApiKeyService {
  public static final String KEY_PREFIX = "olly_live_";

  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
  private static final HexFormat HEX = HexFormat.of();
  private static final int PREFIX_RANDOM_BYTES = 4;
  private static final int SECRET_RANDOM_BYTES = 32;

  private final ApiKeyRepository keys;
  private final TenantService tenants;
  private final TenantContext context;
  private final Clock clock;

  ApiKeyService(ApiKeyRepository keys, TenantService tenants, TenantContext context, Clock clock) {
    this.keys = keys;
    this.tenants = tenants;
    this.context = context;
    this.clock = clock;
  }

  /** Creates a new API key for the current tenant and returns its plaintext secret once. */
  public CreatedApiKey create(String name) {
    return createForTenant(context.currentTenantId(), name);
  }

  /** Creates a new API key for a specific existing tenant and returns its plaintext secret once. */
  public CreatedApiKey createForTenant(UUID tenantId, String name) {
    tenants.find(tenantId).orElseThrow(() -> new TenantNotFoundException(tenantId));
    String visiblePrefix = KEY_PREFIX + randomHex(PREFIX_RANDOM_BYTES);
    String secret = visiblePrefix + "_" + randomSecret();
    ApiKey saved =
        keys.save(ApiKey.create(Ids.newId(), tenantId, name, visiblePrefix, sha256(secret)));
    return new CreatedApiKey(saved.toSummary(), secret);
  }

  /** Lists all API keys in the current tenant, oldest first. */
  public List<ApiKeySummary> list() {
    return keys.findByTenantIdOrderByCreatedAtAscIdAsc(context.currentTenantId()).stream()
        .map(ApiKey::toSummary)
        .toList();
  }

  /** Finds one API key in the current tenant. */
  public Optional<ApiKeySummary> find(UUID id) {
    return keys.findByTenantIdAndId(context.currentTenantId(), id).map(ApiKey::toSummary);
  }

  /** Revokes an active API key in the current tenant. */
  public ApiKeySummary revoke(UUID id) {
    ApiKey key =
        keys.findByTenantIdAndId(context.currentTenantId(), id)
            .orElseThrow(() -> new ApiKeyNotFoundException(id));
    key.revoke(clock.instant());
    return keys.save(key).toSummary();
  }

  /** Verifies a plaintext API key and returns its active owning tenant, or empty if invalid. */
  public Optional<AuthenticatedApiKey> authenticate(String plaintextKey) {
    if (plaintextKey == null || plaintextKey.isBlank()) {
      return Optional.empty();
    }
    String trimmed = plaintextKey.strip();
    if (!trimmed.startsWith(KEY_PREFIX)) {
      return Optional.empty();
    }
    String candidateHash = sha256(trimmed);
    return keys.findByKeyHash(candidateHash)
        .filter(key ->
            !key.isRevoked()
                && MessageDigest.isEqual(
                    key.getKeyHash().getBytes(StandardCharsets.UTF_8),
                    candidateHash.getBytes(StandardCharsets.UTF_8)))
        .map(key -> new AuthenticatedApiKey(key.getId(), key.getTenantId(), key.getName()));
  }

  private static String randomHex(int numBytes) {
    byte[] bytes = new byte[numBytes];
    RANDOM.nextBytes(bytes);
    return HEX.formatHex(bytes);
  }

  private static String randomSecret() {
    byte[] bytes = new byte[SECRET_RANDOM_BYTES];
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
}
