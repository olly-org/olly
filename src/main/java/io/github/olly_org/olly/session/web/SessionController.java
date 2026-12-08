package io.github.olly_org.olly.session.web;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.session.Session;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.session.SessionNotFoundException;
import io.github.olly_org.olly.session.SessionService;
import io.github.olly_org.olly.session.SessionTypes;
import io.github.olly_org.olly.session.UnknownSessionKindException;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@ConditionalOnRole(Role.API)
@RestController
@RequestMapping("/api/{version}")
class SessionController {
  private final SessionService sessions;
  private final SessionTypes types;

  SessionController(SessionService sessions, SessionTypes types) {
    this.sessions = sessions;
    this.types = types;
  }

  @PostMapping(path = "/sessions", version = "1")
  ResponseEntity<SessionResponse> create(
      @Valid @RequestBody CreateSessionRequest request, UriComponentsBuilder uri) {
    Session session = sessions.create(new SessionKind(request.kind()));
    URI location = uri.path("/api/v1/sessions/{id}").buildAndExpand(session.getId()).toUri();
    return ResponseEntity.created(location).body(SessionResponse.from(session));
  }

  @GetMapping(path = "/sessions/{id}", version = "1")
  SessionResponse get(@PathVariable UUID id) {
    return sessions
        .find(id)
        .map(SessionResponse::from)
        .orElseThrow(() -> new SessionNotFoundException(id));
  }

  @GetMapping(path = "/session-kinds", version = "1")
  List<SessionKindResponse> kinds() {
    return types.all().stream()
        .map(SessionKindResponse::from)
        .sorted(Comparator.comparing(SessionKindResponse::id))
        .toList();
  }

  @ExceptionHandler(SessionNotFoundException.class)
  ProblemDetail notFound(SessionNotFoundException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    problem.setTitle("Session not found");
    return problem;
  }

  @ExceptionHandler({UnknownSessionKindException.class, IllegalArgumentException.class})
  ProblemDetail badKind(RuntimeException e) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
    problem.setTitle("Invalid session kind");
    return problem;
  }
}
