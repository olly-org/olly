package io.github.olly_org.olly.session.graphql;

import graphql.GraphQLError;
import graphql.schema.DataFetchingEnvironment;
import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.session.Session;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.session.SessionService;
import io.github.olly_org.olly.session.SessionTypes;
import io.github.olly_org.olly.session.UnknownSessionKindException;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.stereotype.Controller;

@ConditionalOnRole(Role.API)
@Controller
class SessionGraphQlController {
  private final SessionService sessions;
  private final SessionTypes types;

  SessionGraphQlController(SessionService sessions, SessionTypes types) {
    this.sessions = sessions;
    this.types = types;
  }

  @QueryMapping
  Session session(@Argument UUID id) {
    return sessions.find(id).orElse(null);
  }

  @QueryMapping
  Session sessionByJoinCode(@Argument String code) {
    return sessions.findByJoinCode(code).orElse(null);
  }

  @QueryMapping
  List<SessionKindInfo> sessionKinds() {
    return types.all().stream()
        .map(type -> new SessionKindInfo(type.kind().id(), type.displayName()))
        .sorted(Comparator.comparing(SessionKindInfo::id))
        .toList();
  }

  @MutationMapping
  Session createSession(@Argument CreateSessionInput input) {
    return sessions.create(new SessionKind(input.kind()));
  }

  @GraphQlExceptionHandler({UnknownSessionKindException.class, IllegalArgumentException.class})
  GraphQLError badKind(RuntimeException e, DataFetchingEnvironment environment) {
    return GraphQLError.newError()
        .errorType(ErrorType.BAD_REQUEST)
        .message(e.getMessage())
        .path(environment.getExecutionStepInfo().getPath())
        .location(environment.getField().getSourceLocation())
        .build();
  }

  record CreateSessionInput(String kind) {}

  record SessionKindInfo(String id, String displayName) {}
}
