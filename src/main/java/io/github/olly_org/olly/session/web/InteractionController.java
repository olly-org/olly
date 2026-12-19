package io.github.olly_org.olly.session.web;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.session.Interaction;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionNotFoundException;
import io.github.olly_org.olly.session.InteractionService;
import io.github.olly_org.olly.session.InteractionStateException;
import io.github.olly_org.olly.session.InteractionTypes;
import io.github.olly_org.olly.session.InvalidInteractionDefinitionException;
import io.github.olly_org.olly.session.SessionNotFoundException;
import io.github.olly_org.olly.session.UnknownInteractionKindException;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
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
class InteractionController {
  private final InteractionService interactions;
  private final InteractionTypes types;

  InteractionController(InteractionService interactions, InteractionTypes types) {
    this.interactions = interactions;
    this.types = types;
  }

  @PostMapping(path = "/sessions/{sessionId}/interactions", version = "1")
  ResponseEntity<InteractionResponse> create(
      @PathVariable UUID sessionId,
      @Valid @RequestBody CreateInteractionRequest request,
      UriComponentsBuilder uri) {
    Interaction interaction =
        interactions.create(sessionId, new InteractionKind(request.kind()), request.definition());
    URI location =
        uri.path("/api/v1/interactions/{id}").buildAndExpand(interaction.getId()).toUri();
    return ResponseEntity.created(location).body(toResponse(interaction));
  }

  @GetMapping(path = "/sessions/{sessionId}/interactions", version = "1")
  List<InteractionResponse> list(@PathVariable UUID sessionId) {
    return interactions.listForSession(sessionId).stream().map(this::toResponse).toList();
  }

  @GetMapping(path = "/interactions/{id}", version = "1")
  InteractionResponse get(@PathVariable UUID id) {
    return interactions
        .find(id)
        .map(this::toResponse)
        .orElseThrow(() -> new InteractionNotFoundException(id));
  }

  @PostMapping(path = "/interactions/{id}/open", version = "1")
  InteractionResponse open(@PathVariable UUID id) {
    return toResponse(interactions.open(id));
  }

  @PostMapping(path = "/interactions/{id}/close", version = "1")
  InteractionResponse close(@PathVariable UUID id) {
    return toResponse(interactions.close(id));
  }

  private InteractionResponse toResponse(Interaction interaction) {
    return InteractionResponse.from(interaction, interactions.publicDefinitionJson(interaction));
  }

  @GetMapping(path = "/interaction-kinds", version = "1")
  List<InteractionKindResponse> kinds() {
    return types.all().stream()
        .map(InteractionKindResponse::from)
        .sorted(Comparator.comparing(InteractionKindResponse::id))
        .toList();
  }

  @ExceptionHandler(SessionNotFoundException.class)
  ProblemDetail sessionNotFound(SessionNotFoundException e) {
    return problem(HttpStatus.NOT_FOUND, "Session not found", e);
  }

  @ExceptionHandler(InteractionNotFoundException.class)
  ProblemDetail notFound(InteractionNotFoundException e) {
    return problem(HttpStatus.NOT_FOUND, "Interaction not found", e);
  }

  @ExceptionHandler({UnknownInteractionKindException.class, IllegalArgumentException.class})
  ProblemDetail badKind(RuntimeException e) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid interaction kind", e);
  }

  @ExceptionHandler(InvalidInteractionDefinitionException.class)
  ProblemDetail badDefinition(InvalidInteractionDefinitionException e) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid interaction definition", e);
  }

  @ExceptionHandler(InteractionStateException.class)
  ProblemDetail conflict(InteractionStateException e) {
    return problem(HttpStatus.CONFLICT, "Interaction state conflict", e);
  }

  @ExceptionHandler(OptimisticLockingFailureException.class)
  ProblemDetail concurrentChange(OptimisticLockingFailureException e) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.CONFLICT, "The interaction was changed by another request; retry.");
    problem.setTitle("Concurrent change");
    return problem;
  }

  private static ProblemDetail problem(HttpStatus status, String title, RuntimeException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
    problem.setTitle(title);
    return problem;
  }
}
