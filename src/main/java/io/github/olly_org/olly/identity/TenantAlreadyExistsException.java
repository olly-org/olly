package io.github.olly_org.olly.identity;

/** Thrown when creating a tenant with a slug that is already taken. */
public class TenantAlreadyExistsException extends RuntimeException {
  public TenantAlreadyExistsException(String slug) {
    super("Tenant with slug '" + slug + "' already exists.");
  }
}
