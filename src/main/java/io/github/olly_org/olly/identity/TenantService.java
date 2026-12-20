package io.github.olly_org.olly.identity;

import io.github.olly_org.olly.Ids;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/** Creates and looks up tenants. */
@Service
public class TenantService {
  private final TenantRepository tenants;
  private final TenantContext context;

  TenantService(TenantRepository tenants, TenantContext context) {
    this.tenants = tenants;
    this.context = context;
  }

  public Tenant create(String slug, String name) {
    Tenant tenant = Tenant.create(Ids.newId(), slug, name);
    try {
      return tenants.save(tenant);
    } catch (RuntimeException e) {
      if (isDuplicateKey(e)) {
        throw new TenantAlreadyExistsException(tenant.getSlug());
      }
      throw e;
    }
  }

  public Optional<Tenant> find(UUID id) {
    return tenants.findById(id);
  }

  public Optional<Tenant> findBySlug(String slug) {
    if (slug == null || slug.isBlank()) {
      return Optional.empty();
    }
    return tenants.findBySlug(slug.strip());
  }

  public Tenant current() {
    UUID id = context.currentTenantId();
    return tenants.findById(id).orElseThrow(() -> new TenantNotFoundException(id));
  }

  private static boolean isDuplicateKey(Throwable error) {
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof DuplicateKeyException) {
        return true;
      }
    }
    return false;
  }
}
