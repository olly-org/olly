package io.github.olly_org.olly.identity;

import java.util.Objects;
import java.util.UUID;
import org.slf4j.MDC;

/**
 * Binds the active tenant for the current thread and propagates {@code tenantId} to SLF4J MDC.
 * Always close the returned handle in a {@code try}-with-resources block.
 */
public final class TenantScope {
  public static final String MDC_KEY = "tenantId";

  private static final ThreadLocal<UUID> CURRENT = new ThreadLocal<>();

  private TenantScope() {}

  /** Binds {@code tenantId} for the current scope and restores the previous binding on close. */
  public static Handle bind(UUID tenantId) {
    Objects.requireNonNull(tenantId, "tenantId");
    UUID previous = CURRENT.get();
    String previousMdc = MDC.get(MDC_KEY);
    CURRENT.set(tenantId);
    MDC.put(MDC_KEY, tenantId.toString());
    return () -> {
      if (previous == null) {
        CURRENT.remove();
      } else {
        CURRENT.set(previous);
      }
      if (previousMdc == null) {
        MDC.remove(MDC_KEY);
      } else {
        MDC.put(MDC_KEY, previousMdc);
      }
    };
  }

  static UUID current() {
    return CURRENT.get();
  }

  static UUID currentOrDefault() {
    UUID bound = CURRENT.get();
    return bound != null ? bound : TenantContext.DEFAULT_TENANT_ID;
  }

  /** Restores the previous tenant binding and MDC value when closed. */
  public interface Handle extends AutoCloseable {
    @Override
    void close();
  }
}
