package io.github.olly_org.olly.identity;

import java.util.UUID;

/** Authenticated caller resolved from verified credentials or the default anonymous tenant. */
public sealed interface AuthenticatedPrincipal {
  UUID tenantId();

  /** Short identifier for logging, diagnostics and metrics. */
  String method();

  /** Unauthenticated caller scoped to the built-in default tenant when anonymous access is on. */
  record Anonymous(UUID tenantId) implements AuthenticatedPrincipal {
    @Override
    public String method() {
      return "anonymous";
    }
  }

  /** Caller authenticated with a tenant-scoped API key. */
  record ApiKeyPrincipal(UUID tenantId, UUID keyId, String name) implements AuthenticatedPrincipal {
    @Override
    public String method() {
      return "api-key";
    }
  }

  /** Audience participant authenticated with a short-lived participant JWT minted by Olly. */
  record ParticipantPrincipal(UUID tenantId, UUID participantId) implements AuthenticatedPrincipal {
    @Override
    public String method() {
      return "participant-jwt";
    }
  }

  /** Caller authenticated with an externally signed JWT carrying a verified tenant claim. */
  record ExternalPrincipal(UUID tenantId, String subject, String issuer)
      implements AuthenticatedPrincipal {
    @Override
    public String method() {
      return "external-jwt";
    }
  }
}
