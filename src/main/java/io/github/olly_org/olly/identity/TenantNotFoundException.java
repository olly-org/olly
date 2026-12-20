package io.github.olly_org.olly.identity;

import java.util.UUID;

/** Thrown when a tenant doesn't exist. */
public class TenantNotFoundException extends RuntimeException {
  public TenantNotFoundException(UUID id) {
    super("Tenant " + id + " was not found.");
  }
}
