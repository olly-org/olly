package io.github.olly_org.olly.identity;

import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class DefaultTenantContext implements TenantContext {
  private final CurrentPrincipal principals;

  DefaultTenantContext(CurrentPrincipal principals) {
    this.principals = principals;
  }

  @Override
  public UUID currentTenantId() {
    UUID bound = TenantScope.current();
    if (bound != null) {
      return bound;
    }
    return principals.current().map(AuthenticatedPrincipal::tenantId).orElse(DEFAULT_TENANT_ID);
  }
}
