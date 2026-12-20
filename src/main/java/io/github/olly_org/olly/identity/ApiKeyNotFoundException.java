package io.github.olly_org.olly.identity;

import java.util.UUID;

/** Thrown when an API key doesn't exist in the current tenant. */
public class ApiKeyNotFoundException extends RuntimeException {
  public ApiKeyNotFoundException(UUID id) {
    super("API key " + id + " was not found.");
  }
}
