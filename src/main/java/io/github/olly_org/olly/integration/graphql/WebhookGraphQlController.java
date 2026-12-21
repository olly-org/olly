package io.github.olly_org.olly.integration.graphql;

import graphql.GraphQLError;
import graphql.schema.DataFetchingEnvironment;
import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ParticipantPrincipal;
import io.github.olly_org.olly.identity.CurrentPrincipal;
import io.github.olly_org.olly.integration.CreatedWebhook;
import io.github.olly_org.olly.integration.InvalidWebhookUrlException;
import io.github.olly_org.olly.integration.WebhookDeliverySummary;
import io.github.olly_org.olly.integration.WebhookNotFoundException;
import io.github.olly_org.olly.integration.WebhookService;
import io.github.olly_org.olly.integration.WebhookSummary;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.GraphQlExceptionHandler;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;

@ConditionalOnRole(Role.API)
@Controller
class WebhookGraphQlController {
  private final WebhookService webhooks;
  private final CurrentPrincipal principals;

  WebhookGraphQlController(WebhookService webhooks, CurrentPrincipal principals) {
    this.webhooks = webhooks;
    this.principals = principals;
  }

  @QueryMapping
  List<WebhookPayload> webhooks() {
    requireOperator();
    return webhooks.list().stream().map(WebhookPayload::from).toList();
  }

  @QueryMapping
  WebhookPayload webhook(@Argument UUID id) {
    requireOperator();
    return webhooks.find(id).map(WebhookPayload::from).orElse(null);
  }

  @QueryMapping
  List<WebhookDeliveryPayload> webhookDeliveries(@Argument UUID webhookId) {
    requireOperator();
    return webhooks.listDeliveries(webhookId).stream().map(WebhookDeliveryPayload::from).toList();
  }

  @MutationMapping
  CreatedWebhookPayload createWebhook(@Argument CreateWebhookInput input) {
    requireOperator();
    return CreatedWebhookPayload.from(
        webhooks.create(input.url(), input.description(), input.eventTypes()));
  }

  @MutationMapping
  WebhookPayload updateWebhook(@Argument UUID id, @Argument UpdateWebhookInput input) {
    requireOperator();
    return WebhookPayload.from(
        webhooks.update(id, input.url(), input.description(), input.eventTypes(), input.enabled()));
  }

  @MutationMapping
  boolean deleteWebhook(@Argument UUID id) {
    requireOperator();
    webhooks.delete(id);
    return true;
  }

  @GraphQlExceptionHandler(AccessDeniedException.class)
  GraphQLError forbidden(AccessDeniedException e, DataFetchingEnvironment environment) {
    return error(ErrorType.FORBIDDEN, e.getMessage(), environment);
  }

  @GraphQlExceptionHandler(WebhookNotFoundException.class)
  GraphQLError notFound(WebhookNotFoundException e, DataFetchingEnvironment environment) {
    return error(ErrorType.NOT_FOUND, e.getMessage(), environment);
  }

  @GraphQlExceptionHandler({InvalidWebhookUrlException.class, IllegalArgumentException.class})
  GraphQLError badRequest(RuntimeException e, DataFetchingEnvironment environment) {
    return error(ErrorType.BAD_REQUEST, e.getMessage(), environment);
  }

  private void requireOperator() {
    if (principals.current().orElse(null) instanceof ParticipantPrincipal) {
      throw new AccessDeniedException("Insufficient permissions for webhook operations");
    }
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

  record CreateWebhookInput(String url, String description, List<String> eventTypes) {}

  record UpdateWebhookInput(
      String url, String description, List<String> eventTypes, Boolean enabled) {}

  record WebhookPayload(
      UUID id,
      String url,
      String description,
      List<String> eventTypes,
      boolean enabled,
      int consecutiveFailures,
      String circuitOpenUntil,
      String createdAt,
      String updatedAt) {
    static WebhookPayload from(WebhookSummary webhook) {
      return new WebhookPayload(
          webhook.id(),
          webhook.url(),
          webhook.description(),
          webhook.eventTypes(),
          webhook.enabled(),
          webhook.consecutiveFailures(),
          iso(webhook.circuitOpenUntil()),
          iso(webhook.createdAt()),
          iso(webhook.updatedAt()));
    }
  }

  record CreatedWebhookPayload(
      UUID id,
      String url,
      String description,
      List<String> eventTypes,
      boolean enabled,
      int consecutiveFailures,
      String circuitOpenUntil,
      String createdAt,
      String updatedAt,
      String signingSecret) {
    static CreatedWebhookPayload from(CreatedWebhook created) {
      WebhookSummary webhook = created.webhook();
      return new CreatedWebhookPayload(
          webhook.id(),
          webhook.url(),
          webhook.description(),
          webhook.eventTypes(),
          webhook.enabled(),
          webhook.consecutiveFailures(),
          iso(webhook.circuitOpenUntil()),
          iso(webhook.createdAt()),
          iso(webhook.updatedAt()),
          created.signingSecret());
    }
  }

  record WebhookDeliveryPayload(
      UUID id,
      UUID webhookId,
      String eventId,
      String eventType,
      String state,
      int attempts,
      String nextAttemptAt,
      Integer lastStatusCode,
      String lastError,
      String deliveredAt,
      String createdAt,
      String updatedAt) {
    static WebhookDeliveryPayload from(WebhookDeliverySummary delivery) {
      return new WebhookDeliveryPayload(
          delivery.id(),
          delivery.webhookId(),
          delivery.eventId(),
          delivery.eventType(),
          delivery.state(),
          delivery.attempts(),
          iso(delivery.nextAttemptAt()),
          delivery.lastStatusCode(),
          delivery.lastError(),
          iso(delivery.deliveredAt()),
          iso(delivery.createdAt()),
          iso(delivery.updatedAt()));
    }
  }
}
