package io.github.olly_org.olly.identity.web;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.identity.ApiKeyNotFoundException;
import io.github.olly_org.olly.identity.ApiKeyService;
import io.github.olly_org.olly.identity.ApiKeyStateException;
import io.github.olly_org.olly.identity.CreatedApiKey;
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
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

@ConditionalOnRole(Role.API)
@RestController
@RequestMapping("/api/{version}")
class ApiKeyController {
  private final ApiKeyService apiKeys;

  ApiKeyController(ApiKeyService apiKeys) {
    this.apiKeys = apiKeys;
  }

  @PostMapping(path = "/api-keys", version = "1")
  ResponseEntity<CreatedApiKeyResponse> create(
      @Valid @RequestBody CreateApiKeyRequest request, UriComponentsBuilder uri) {
    CreatedApiKey created = apiKeys.create(request.name());
    URI location = uri.path("/api/v1/api-keys/{id}").buildAndExpand(created.key().id()).toUri();
    return ResponseEntity.created(location).body(CreatedApiKeyResponse.from(created));
  }

  @GetMapping(path = "/api-keys", version = "1")
  List<ApiKeyResponse> list() {
    return apiKeys.list().stream().map(ApiKeyResponse::from).toList();
  }

  @GetMapping(path = "/api-keys/{id}", version = "1")
  ApiKeyResponse get(@PathVariable UUID id) {
    return apiKeys
        .find(id)
        .map(ApiKeyResponse::from)
        .orElseThrow(() -> new ApiKeyNotFoundException(id));
  }

  @DeleteMapping(path = "/api-keys/{id}", version = "1")
  ApiKeyResponse revoke(@PathVariable UUID id) {
    return ApiKeyResponse.from(apiKeys.revoke(id));
  }

  @ExceptionHandler(ApiKeyNotFoundException.class)
  ProblemDetail notFound(ApiKeyNotFoundException e) {
    return problem(HttpStatus.NOT_FOUND, "API key not found", e);
  }

  @ExceptionHandler(ApiKeyStateException.class)
  ProblemDetail conflict(ApiKeyStateException e) {
    return problem(HttpStatus.CONFLICT, "API key state conflict", e);
  }

  @ExceptionHandler(IllegalArgumentException.class)
  ProblemDetail badRequest(IllegalArgumentException e) {
    return problem(HttpStatus.BAD_REQUEST, "Invalid API key request", e);
  }

  private static ProblemDetail problem(HttpStatus status, String title, RuntimeException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
    problem.setTitle(title);
    return problem;
  }
}
