package io.github.olly_org.olly.voting.web;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.voting.ingest.InteractionNotOpenException;
import io.github.olly_org.olly.voting.ingest.InvalidVoteException;
import io.github.olly_org.olly.voting.ingest.ParticipantMismatchException;
import io.github.olly_org.olly.voting.ingest.VoteService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@ConditionalOnRole(Role.API)
@RestController
@RequestMapping("/api/{version}")
class VoteController {
  private final VoteService votes;

  VoteController(VoteService votes) {
    this.votes = votes;
  }

  @PostMapping(path = "/interactions/{interactionId}/votes", version = "1")
  ResponseEntity<VoteResponse> cast(
      @PathVariable UUID interactionId, @Valid @RequestBody CastVoteRequest request) {
    votes.cast(interactionId, request.voteId(), request.participantId(), request.choice());
    return ResponseEntity.accepted().body(new VoteResponse(request.voteId()));
  }

  @ExceptionHandler(InteractionNotOpenException.class)
  ProblemDetail notOpen(InteractionNotOpenException e) {
    return problem(HttpStatus.CONFLICT, "Interaction not open", e);
  }

  @ExceptionHandler(InvalidVoteException.class)
  ProblemDetail invalid(InvalidVoteException e) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid vote", e);
  }

  @ExceptionHandler(ParticipantMismatchException.class)
  ProblemDetail mismatch(ParticipantMismatchException e) {
    return problem(HttpStatus.FORBIDDEN, "Participant mismatch", e);
  }

  private static ProblemDetail problem(HttpStatus status, String title, RuntimeException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
    problem.setTitle(title);
    return problem;
  }
}
