package io.github.olly_org.olly.voting.web;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.voting.tally.TallyService;
import io.github.olly_org.olly.voting.tally.TallySnapshot;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@ConditionalOnRole(Role.API)
@RestController
@RequestMapping("/api/{version}")
class TallyController {
  private final TallyService tallies;

  TallyController(TallyService tallies) {
    this.tallies = tallies;
  }

  @GetMapping(path = "/interactions/{interactionId}/tally", version = "1")
  TallySnapshot get(@PathVariable UUID interactionId) {
    return tallies.latest(interactionId).orElseThrow(() -> notFound(interactionId));
  }

  private static ErrorResponseException notFound(UUID interactionId) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.NOT_FOUND,
            "Interaction " + interactionId + " doesn't exist or hasn't been opened.");
    problem.setTitle("Tally not found");
    return new ErrorResponseException(HttpStatus.NOT_FOUND, problem, null);
  }
}
