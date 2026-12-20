package io.github.olly_org.olly.identity.web;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal;
import io.github.olly_org.olly.identity.AuthenticationMethodDisabledException;
import io.github.olly_org.olly.identity.CurrentPrincipal;
import io.github.olly_org.olly.identity.ParticipantTokenService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@ConditionalOnRole(Role.API)
@RestController
@RequestMapping("/api/{version}/auth")
class AuthController {
  private final ParticipantTokenService participantTokens;
  private final CurrentPrincipal principals;

  AuthController(ParticipantTokenService participantTokens, CurrentPrincipal principals) {
    this.participantTokens = participantTokens;
    this.principals = principals;
  }

  @PostMapping(path = "/participant-token", version = "1")
  ParticipantTokenResponse issueParticipantToken(
      @RequestBody(required = false) ParticipantTokenRequest request) {
    return ParticipantTokenResponse.from(
        participantTokens.issue(request == null ? null : request.participantId()));
  }

  @GetMapping(path = "/me", version = "1")
  PrincipalResponse me() {
    AuthenticatedPrincipal principal =
        principals
            .current()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
    return PrincipalResponse.from(principal);
  }

  @ExceptionHandler(AuthenticationMethodDisabledException.class)
  ProblemDetail disabled(AuthenticationMethodDisabledException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, e.getMessage());
    problem.setTitle("Authentication method disabled");
    return problem;
  }
}
