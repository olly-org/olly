package io.github.olly_org.olly.identity;

import java.util.Optional;

/** Returns the authenticated principal bound to the current execution, if any. */
public interface CurrentPrincipal {
  Optional<AuthenticatedPrincipal> current();
}
