package io.github.olly_org.olly.identity;

/** Raised when a caller invokes an authentication flow that has been disabled in configuration. */
public class AuthenticationMethodDisabledException extends RuntimeException {
  public AuthenticationMethodDisabledException(String message) {
    super(message);
  }
}
