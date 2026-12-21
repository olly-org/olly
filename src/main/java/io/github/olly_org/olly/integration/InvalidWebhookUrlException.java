package io.github.olly_org.olly.integration;

/** Raised when a webhook URL fails scheme, syntax or SSRF address validation. */
public class InvalidWebhookUrlException extends RuntimeException {
  public InvalidWebhookUrlException(String message) {
    super(message);
  }
}
