package io.github.olly_org.olly.integration.web;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.integration.CreatedWebhook;
import io.github.olly_org.olly.integration.InvalidWebhookUrlException;
import io.github.olly_org.olly.integration.WebhookNotFoundException;
import io.github.olly_org.olly.integration.WebhookService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@ConditionalOnRole(Role.API)
@RestController
@RequestMapping("/api/{version}")
class WebhookController {
  private final WebhookService webhooks;

  WebhookController(WebhookService webhooks) {
    this.webhooks = webhooks;
  }

  @PostMapping(path = "/webhooks", version = "1")
  ResponseEntity<CreatedWebhookResponse> create(
      @Valid @RequestBody CreateWebhookRequest request, UriComponentsBuilder uri) {
    CreatedWebhook created =
        webhooks.create(request.url(), request.description(), request.eventTypes());
    URI location = uri.path("/api/v1/webhooks/{id}").buildAndExpand(created.webhook().id()).toUri();
    return ResponseEntity.created(location).body(CreatedWebhookResponse.from(created));
  }

  @GetMapping(path = "/webhooks", version = "1")
  List<WebhookResponse> list() {
    return webhooks.list().stream().map(WebhookResponse::from).toList();
  }

  @GetMapping(path = "/webhooks/{id}", version = "1")
  WebhookResponse get(@PathVariable UUID id) {
    return webhooks
        .find(id)
        .map(WebhookResponse::from)
        .orElseThrow(() -> new WebhookNotFoundException(id));
  }

  @PatchMapping(path = "/webhooks/{id}", version = "1")
  WebhookResponse update(@PathVariable UUID id, @RequestBody UpdateWebhookRequest request) {
    return WebhookResponse.from(
        webhooks.update(
            id, request.url(), request.description(), request.eventTypes(), request.enabled()));
  }

  @DeleteMapping(path = "/webhooks/{id}", version = "1")
  ResponseEntity<Void> delete(@PathVariable UUID id) {
    webhooks.delete(id);
    return ResponseEntity.noContent().build();
  }

  @GetMapping(path = "/webhooks/{id}/deliveries", version = "1")
  List<WebhookDeliveryResponse> deliveries(@PathVariable UUID id) {
    return webhooks.listDeliveries(id).stream().map(WebhookDeliveryResponse::from).toList();
  }

  @ExceptionHandler(WebhookNotFoundException.class)
  ProblemDetail notFound(WebhookNotFoundException e) {
    return problem(HttpStatus.NOT_FOUND, "Webhook not found", e);
  }

  @ExceptionHandler({InvalidWebhookUrlException.class, IllegalArgumentException.class})
  ProblemDetail badRequest(RuntimeException e) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid webhook request", e);
  }

  private static ProblemDetail problem(HttpStatus status, String title, RuntimeException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
    problem.setTitle(title);
    return problem;
  }
}
