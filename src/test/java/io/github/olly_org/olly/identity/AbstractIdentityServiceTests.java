package io.github.olly_org.olly.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootTest
abstract class AbstractIdentityServiceTests {

  @Autowired TenantService tenants;

  @Autowired ApiKeyService apiKeys;

  @Autowired TenantContext tenantContext;

  @Autowired JdbcTemplate jdbc;

  @Test
  void createsTenantsAndRejectsDuplicateOrInvalidSlugs() {
    String slug = "acme-" + UUID.randomUUID().toString().substring(0, 8);
    Tenant created = tenants.create(slug, "Acme Corp");

    assertThat(created.getId().version()).isEqualTo(7);
    assertThat(tenants.find(created.getId()))
        .hasValueSatisfying(t -> assertThat(t.getSlug()).isEqualTo(slug));
    assertThat(tenants.findBySlug(slug))
        .hasValueSatisfying(t -> assertThat(t.getId()).isEqualTo(created.getId()));

    assertThatThrownBy(() -> tenants.create(slug, "Duplicate"))
        .isInstanceOf(TenantAlreadyExistsException.class);
    assertThatThrownBy(() -> tenants.create("Not Valid", "Bad"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void createsHashesAuthenticatesAndRevokesApiKeysWithoutStoringSecrets() {
    String slug = "keys-" + UUID.randomUUID().toString().substring(0, 8);
    Tenant tenant = tenants.create(slug, "Key Tenant");

    CreatedApiKey created = apiKeys.createForTenant(tenant.getId(), "Backend integration");
    assertThat(created.secretKey()).startsWith(created.key().keyPrefix() + "_");
    assertThat(created.key().keyPrefix()).startsWith(ApiKeyService.KEY_PREFIX);

    // Database must store only the SHA-256 digest, never the plaintext secret.
    String storedHash =
        jdbc.queryForObject(
            "SELECT key_hash FROM api_keys WHERE id = ?", String.class, created.key().id());
    assertThat(storedHash).hasSize(64).doesNotContain(created.secretKey());

    assertThat(apiKeys.authenticate(created.secretKey()))
        .contains(
            new AuthenticatedApiKey(created.key().id(), tenant.getId(), "Backend integration"));
    assertThat(apiKeys.authenticate(created.secretKey() + "x")).isEmpty();
    assertThat(apiKeys.authenticate("wrong_prefix_123")).isEmpty();

    try (var _ = TenantScope.bind(tenant.getId())) {
      ApiKeySummary revoked = apiKeys.revoke(created.key().id());
      assertThat(revoked.revokedAt()).isNotNull();
      assertThatThrownBy(() -> apiKeys.revoke(created.key().id()))
          .isInstanceOf(ApiKeyStateException.class);
    }

    assertThat(apiKeys.authenticate(created.secretKey())).isEmpty();
  }

  @Test
  void bindsTenantScopeWithMdcAndIsolatesKeysAcrossTenants() {
    Tenant tenantA =
        tenants.create("a-" + UUID.randomUUID().toString().substring(0, 8), "Tenant A");
    Tenant tenantB =
        tenants.create("b-" + UUID.randomUUID().toString().substring(0, 8), "Tenant B");

    assertThat(tenantContext.currentTenantId()).isEqualTo(TenantContext.DEFAULT_TENANT_ID);
    assertThat(MDC.get(TenantScope.MDC_KEY)).isNull();

    UUID keyAId;
    try (var _ = TenantScope.bind(tenantA.getId())) {
      assertThat(tenantContext.currentTenantId()).isEqualTo(tenantA.getId());
      assertThat(MDC.get(TenantScope.MDC_KEY)).isEqualTo(tenantA.getId().toString());
      keyAId = apiKeys.create("A key").key().id();

      try (var _ = TenantScope.bind(tenantB.getId())) {
        assertThat(tenantContext.currentTenantId()).isEqualTo(tenantB.getId());
        assertThat(MDC.get(TenantScope.MDC_KEY)).isEqualTo(tenantB.getId().toString());
        assertThat(apiKeys.find(keyAId)).isEmpty();
        assertThat(apiKeys.list()).isEmpty();
        assertThatThrownBy(() -> apiKeys.revoke(keyAId))
            .isInstanceOf(ApiKeyNotFoundException.class);
      }

      // Outer scope restored cleanly.
      assertThat(tenantContext.currentTenantId()).isEqualTo(tenantA.getId());
      assertThat(MDC.get(TenantScope.MDC_KEY)).isEqualTo(tenantA.getId().toString());
      assertThat(apiKeys.find(keyAId)).isPresent();
    }

    assertThat(tenantContext.currentTenantId()).isEqualTo(TenantContext.DEFAULT_TENANT_ID);
    assertThat(MDC.get(TenantScope.MDC_KEY)).isNull();
  }
}
