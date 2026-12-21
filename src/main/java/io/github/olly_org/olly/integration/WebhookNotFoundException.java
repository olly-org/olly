package io.github.olly_org.olly.integration;

import java.util.UUID;

/** Raised when a webhook does not exist in the current tenant. */
public class WebhookNotFoundException extends RuntimeException {
  public WebhookNotFoundException(UUID id) {
    super("Webhook " + id + " not found.");
  }
}
