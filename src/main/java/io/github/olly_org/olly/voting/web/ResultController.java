package io.github.olly_org.olly.voting.web;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.voting.result.InteractionResult;
import io.github.olly_org.olly.voting.result.ResultService;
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
class ResultController {
  private final ResultService results;

  ResultController(ResultService results) {
    this.results = results;
  }

  @GetMapping(path = "/interactions/{interactionId}/result", version = "1")
  InteractionResult get(@PathVariable UUID interactionId) {
    return results.find(interactionId).orElseThrow(() -> notFound(interactionId));
  }

  private static ErrorResponseException notFound(UUID interactionId) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.NOT_FOUND,
            "Interaction " + interactionId + " doesn't exist or its result isn't final yet.");
    problem.setTitle("Result not found");
    return new ErrorResponseException(HttpStatus.NOT_FOUND, problem, null);
  }
}
