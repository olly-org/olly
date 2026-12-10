package io.github.olly_org.olly.voting.graphql;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.voting.result.InteractionResult;
import io.github.olly_org.olly.voting.result.ResultService;
import java.util.UUID;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

@ConditionalOnRole(Role.API)
@Controller
class ResultGraphQlController {
  private final ResultService results;

  ResultGraphQlController(ResultService results) {
    this.results = results;
  }

  @QueryMapping
  InteractionResult result(@Argument UUID interactionId) {
    return results.find(interactionId).orElse(null);
  }
}
