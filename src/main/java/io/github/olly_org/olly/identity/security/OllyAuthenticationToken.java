package io.github.olly_org.olly.identity.security;

import io.github.olly_org.olly.identity.AuthenticatedPrincipal;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.Anonymous;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ApiKeyPrincipal;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ExternalPrincipal;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ParticipantPrincipal;
import java.util.Collection;
import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/** Spring Security authentication token carrying a verified {@link AuthenticatedPrincipal}. */
final class OllyAuthenticationToken extends AbstractAuthenticationToken {
  private static final List<GrantedAuthority> OPERATOR_AUTHORITIES =
      List.of(
          new SimpleGrantedAuthority("ROLE_OPERATOR"),
          new SimpleGrantedAuthority("ROLE_PARTICIPANT"));
  private static final List<GrantedAuthority> PARTICIPANT_AUTHORITIES =
      List.of(new SimpleGrantedAuthority("ROLE_PARTICIPANT"));

  private final AuthenticatedPrincipal principal;

  private OllyAuthenticationToken(
      AuthenticatedPrincipal principal, Collection<? extends GrantedAuthority> authorities) {
    super(authorities);
    this.principal = principal;
    setAuthenticated(true);
  }

  static OllyAuthenticationToken forPrincipal(AuthenticatedPrincipal principal) {
    List<GrantedAuthority> authorities =
        switch (principal) {
          case ParticipantPrincipal _ -> PARTICIPANT_AUTHORITIES;
          case Anonymous _, ApiKeyPrincipal _, ExternalPrincipal _ -> OPERATOR_AUTHORITIES;
        };
    return new OllyAuthenticationToken(principal, authorities);
  }

  @Override
  public Object getCredentials() {
    return "";
  }

  @Override
  public AuthenticatedPrincipal getPrincipal() {
    return principal;
  }

  @Override
  public String getName() {
    return switch (principal) {
      case Anonymous a -> "anonymous:" + a.tenantId();
      case ApiKeyPrincipal k -> "api-key:" + k.keyId();
      case ParticipantPrincipal p -> "participant:" + p.participantId();
      case ExternalPrincipal e -> "external:" + e.subject();
    };
  }
}
