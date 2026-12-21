package io.github.olly_org.olly.identity.security;

import io.github.olly_org.olly.OllyProperties.AuthSettings;
import io.github.olly_org.olly.identity.ApiKeyService;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.Anonymous;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ApiKeyPrincipal;
import io.github.olly_org.olly.identity.ParticipantTokenService;
import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.identity.TenantScope;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates requests from verified headers ({@code Authorization: Bearer} or {@code X-Api-Key})
 * and binds {@link TenantScope} strictly from the verified credential. Never reads client-supplied
 * tenant headers or query-string credentials, and never falls back to anonymous when a credential
 * was supplied and rejected.
 */
final class OllyAuthenticationFilter extends OncePerRequestFilter {
  static final String API_KEY_HEADER = "X-Api-Key";
  static final String AUTH_METRIC = "olly.auth.requests";
  private static final String BEARER_PREFIX = "Bearer ";

  private final AuthSettings auth;
  private final ApiKeyService apiKeys;
  private final ParticipantTokenService participantTokens;
  private final ExternalJwtVerifier externalJwt;
  private final SecurityProblemWriter problems;
  private final MeterRegistry meters;

  OllyAuthenticationFilter(
      AuthSettings auth,
      ApiKeyService apiKeys,
      ParticipantTokenService participantTokens,
      ExternalJwtVerifier externalJwt,
      SecurityProblemWriter problems,
      MeterRegistry meters) {
    this.auth = auth;
    this.apiKeys = apiKeys;
    this.participantTokens = participantTokens;
    this.externalJwt = externalJwt;
    this.problems = problems;
    this.meters = meters;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
    String apiKeyHeader = request.getHeader(API_KEY_HEADER);

    if (authorization != null && apiKeyHeader != null) {
      unauthorized(
          request, response, "header", "Provide either Authorization or X-Api-Key, not both");
      return;
    }

    AuthenticatedPrincipal principal;
    if (apiKeyHeader != null) {
      Optional<AuthenticatedPrincipal> resolved =
          authenticateApiKey(apiKeyHeader, request, response);
      if (resolved.isEmpty()) {
        return;
      }
      principal = resolved.get();
    } else if (authorization != null) {
      Optional<AuthenticatedPrincipal> resolved =
          authenticateBearer(authorization, request, response);
      if (resolved.isEmpty()) {
        return;
      }
      principal = resolved.get();
    } else if (auth.anonymous().enabled()) {
      principal = new Anonymous(TenantContext.DEFAULT_TENANT_ID);
    } else {
      chain.doFilter(request, response);
      return;
    }

    recordMetric(principal.method(), "authenticated");
    SecurityContextHolder.getContext()
        .setAuthentication(OllyAuthenticationToken.forPrincipal(principal));
    try (TenantScope.Handle _ = TenantScope.bind(principal.tenantId())) {
      chain.doFilter(request, response);
    }
  }

  private Optional<AuthenticatedPrincipal> authenticateApiKey(
      String rawKey, HttpServletRequest request, HttpServletResponse response) throws IOException {
    if (!auth.apiKey().enabled()) {
      unauthorized(request, response, "api-key", "API key authentication is disabled");
      return Optional.empty();
    }
    Optional<AuthenticatedPrincipal> resolved =
        apiKeys
            .authenticate(rawKey)
            .map(key -> new ApiKeyPrincipal(key.tenantId(), key.keyId(), key.name()));
    if (resolved.isEmpty()) {
      unauthorized(request, response, "api-key", "Invalid or revoked API key");
    }
    return resolved;
  }

  private Optional<AuthenticatedPrincipal> authenticateBearer(
      String authorization, HttpServletRequest request, HttpServletResponse response)
      throws IOException {
    if (!authorization.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
      unauthorized(
          request, response, "header", "Unsupported Authorization scheme; expected Bearer");
      return Optional.empty();
    }
    String token = authorization.substring(BEARER_PREFIX.length()).strip();
    if (token.isEmpty()) {
      unauthorized(request, response, "bearer", "Missing Bearer token");
      return Optional.empty();
    }
    if (token.startsWith(ApiKeyService.KEY_PREFIX)) {
      return authenticateApiKey(token, request, response);
    }
    Optional<AuthenticatedPrincipal> participant =
        participantTokens.verify(token).map(AuthenticatedPrincipal.class::cast);
    if (participant.isPresent()) {
      return participant;
    }
    Optional<AuthenticatedPrincipal> external =
        externalJwt.verify(token).map(AuthenticatedPrincipal.class::cast);
    if (external.isPresent()) {
      return external;
    }
    unauthorized(request, response, "bearer", "Invalid or expired Bearer token");
    return Optional.empty();
  }

  private void unauthorized(
      HttpServletRequest request, HttpServletResponse response, String method, String detail)
      throws IOException {
    recordMetric(method, "rejected");
    problems.write(request, response, HttpStatus.UNAUTHORIZED, "Unauthorized", detail);
  }

  private void recordMetric(String method, String outcome) {
    Counter.builder(AUTH_METRIC)
        .description("HTTP authentication decisions")
        .tag("method", method)
        .tag("outcome", outcome)
        .register(meters)
        .increment();
  }
}
