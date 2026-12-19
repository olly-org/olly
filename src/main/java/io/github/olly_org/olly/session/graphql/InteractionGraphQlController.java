package io.github.olly_org.olly.session.graphql;

import graphql.GraphQLError;
import graphql.schema.DataFetchingEnvironment;
import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.session.Interaction;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionNotFoundException;
import io.github.olly_org.olly.session.InteractionService;
import io.github.olly_org.olly.session.InteractionStateException;
import io.github.olly_org.olly.session.InteractionTypes;
import io.github.olly_org.olly.session.InvalidInteractionDefinitionException;
import io.github.olly_org.olly.session.Session;
import io.github.olly_org.olly.session.SessionNotFoundException;
import io.github.olly_org.olly.session.UnknownInteractionKindException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.BatchMapping;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.data.method.annotation.SchemaMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.stereotype.Controller;
import tools.jackson.databind.json.JsonMapper;

@ConditionalOnRole(Role.API)
@Controller
class InteractionGraphQlController {
  private final InteractionService interactions;
  private final InteractionTypes types;
  private final JsonMapper json;

  InteractionGraphQlController(
      InteractionService interactions, InteractionTypes types, JsonMapper json) {
    this.interactions = interactions;
    this.types = types;
    this.json = json;
  }

  @QueryMapping
  Interaction interaction(@Argument UUID id) {
    return interactions.find(id).orElse(null);
  }

  @QueryMapping
  List<InteractionKindInfo> interactionKinds() {
    return types.all().stream()
        .map(type -> new InteractionKindInfo(type.kind().id(), type.displayName()))
        .sorted(Comparator.comparing(InteractionKindInfo::id))
        .toList();
  }

  @BatchMapping(typeName = "Session")
  Map<Session, List<Interaction>> interactions(List<Session> sessions) {
    Map<UUID, List<Interaction>> bySession =
        interactions.listForSessions(sessions.stream().map(Session::getId).toList());
    Map<Session, List<Interaction>> result = new LinkedHashMap<>();
    sessions.forEach(session -> result.put(session, bySession.get(session.getId())));
    return result;
  }

  @SchemaMapping(typeName = "Interaction")
  Object definition(Interaction interaction) {
    return json.readValue(interactions.publicDefinitionJson(interaction), Object.class);
  }

  @MutationMapping
  Interaction createInteraction(@Argument CreateInteractionInput input) {
    return interactions.create(
        input.sessionId(), new InteractionKind(input.kind()), json.valueToTree(input.definition()));
  }

  @MutationMapping
  Interaction openInteraction(@Argument UUID id) {
    return interactions.open(id);
  }

  @MutationMapping
  Interaction closeInteraction(@Argument UUID id) {
    return interactions.close(id);
  }

  @GraphQlExceptionHandler({SessionNotFoundException.class, InteractionNotFoundException.class})
  GraphQLError notFound(RuntimeException e, DataFetchingEnvironment environment) {
    return error(ErrorType.NOT_FOUND, e.getMessage(), environment);
  }

  @GraphQlExceptionHandler({
    UnknownInteractionKindException.class,
    InvalidInteractionDefinitionException.class,
    InteractionStateException.class,
    IllegalArgumentException.class
  })
  GraphQLError badRequest(RuntimeException e, DataFetchingEnvironment environment) {
    return error(ErrorType.BAD_REQUEST, e.getMessage(), environment);
  }

  @GraphQlExceptionHandler(OptimisticLockingFailureException.class)
  GraphQLError concurrentChange(
      OptimisticLockingFailureException e, DataFetchingEnvironment environment) {
    return error(
        ErrorType.BAD_REQUEST,
        "The interaction was changed by another request; retry.",
        environment);
  }

  private static GraphQLError error(
      ErrorType type, String message, DataFetchingEnvironment environment) {
    return GraphQLError.newError()
        .errorType(type)
        .message(message)
        .path(environment.getExecutionStepInfo().getPath())
        .location(environment.getField().getSourceLocation())
        .build();
  }

  record CreateInteractionInput(UUID sessionId, String kind, Object definition) {}

  record InteractionKindInfo(String id, String displayName) {}
}
