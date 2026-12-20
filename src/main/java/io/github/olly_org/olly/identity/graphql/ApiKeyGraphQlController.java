package io.github.olly_org.olly.identity.graphql;

import graphql.GraphQLError;
import graphql.schema.DataFetchingEnvironment;
import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.identity.ApiKeyNotFoundException;
import io.github.olly_org.olly.identity.ApiKeyService;
import io.github.olly_org.olly.identity.ApiKeyStateException;
import io.github.olly_org.olly.identity.ApiKeySummary;
import io.github.olly_org.olly.identity.CreatedApiKey;
import java.time.Instant;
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
class ApiKeyGraphQlController {
  private final ApiKeyService apiKeys;

  ApiKeyGraphQlController(ApiKeyService apiKeys) {
    this.apiKeys = apiKeys;
  }

  @QueryMapping
  List<ApiKeyPayload> apiKeys() {
    return apiKeys.list().stream().map(ApiKeyPayload::from).toList();
  }

  @QueryMapping
  ApiKeyPayload apiKey(@Argument UUID id) {
    return apiKeys.find(id).map(ApiKeyPayload::from).orElse(null);
  }

  @MutationMapping
  CreatedApiKeyPayload createApiKey(@Argument CreateApiKeyInput input) {
    return CreatedApiKeyPayload.from(apiKeys.create(input.name()));
  }

  @MutationMapping
  ApiKeyPayload revokeApiKey(@Argument UUID id) {
    return ApiKeyPayload.from(apiKeys.revoke(id));
  }

  @GraphQlExceptionHandler(ApiKeyNotFoundException.class)
  GraphQLError notFound(ApiKeyNotFoundException e, DataFetchingEnvironment environment) {
    return error(ErrorType.NOT_FOUND, e.getMessage(), environment);
  }

  @GraphQlExceptionHandler({ApiKeyStateException.class, IllegalArgumentException.class})
  GraphQLError badRequest(RuntimeException e, DataFetchingEnvironment environment) {
    return error(ErrorType.BAD_REQUEST, e.getMessage(), environment);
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

  private static String iso(Instant instant) {
    return instant == null ? null : instant.toString();
  }

  record CreateApiKeyInput(String name) {}

  record ApiKeyPayload(UUID id, String name, String keyPrefix, String createdAt, String revokedAt) {
    static ApiKeyPayload from(ApiKeySummary key) {
      return new ApiKeyPayload(
          key.id(), key.name(), key.keyPrefix(), iso(key.createdAt()), iso(key.revokedAt()));
    }
  }

  record CreatedApiKeyPayload(
      UUID id,
      String name,
      String keyPrefix,
      String createdAt,
      String revokedAt,
      String secretKey) {
    static CreatedApiKeyPayload from(CreatedApiKey created) {
      ApiKeySummary key = created.key();
      return new CreatedApiKeyPayload(
          key.id(),
          key.name(),
          key.keyPrefix(),
          iso(key.createdAt()),
          iso(key.revokedAt()),
          created.secretKey());
    }
  }
}
