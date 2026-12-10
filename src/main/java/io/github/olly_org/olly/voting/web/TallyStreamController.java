package io.github.olly_org.olly.voting.web;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.session.InteractionNotFoundException;
import io.github.olly_org.olly.voting.tally.TallyService;
import io.github.olly_org.olly.voting.tally.TallySnapshot;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

@ConditionalOnRole(Role.GATEWAY)
@RestController
@RequestMapping("/api/{version}")
class TallyStreamController {
  private final TallyService tallies;

  TallyStreamController(TallyService tallies) {
    this.tallies = tallies;
  }

  @GetMapping(
      path = "/interactions/{interactionId}/tally/stream",
      version = "1",
      produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  Flux<TallySnapshot> stream(@PathVariable UUID interactionId) {
    return tallies.updates(interactionId);
  }

  @ExceptionHandler(InteractionNotFoundException.class)
  ProblemDetail notFound(InteractionNotFoundException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    problem.setTitle("Interaction not found");
    return problem;
  }
}
