package io.github.olly_org.olly.identity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import io.github.olly_org.olly.identity.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ApiKeyApiTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_LIST =
      new ParameterizedTypeReference<>() {};
  private static final String SUMMARY_FIELDS = "{ id name keyPrefix createdAt revokedAt }";

  @Value("${local.server.port}")
  int port;

  private RestClient http;

  @BeforeEach
  void setUp() {
    http =
        RestClient.builder()
            .baseUrl("http://localhost:" + port)
            .defaultStatusHandler(status -> true, (request, response) -> {})
            .build();
  }

  @Test
  void createsListsGetsAndRevokesApiKeysWithRestAndGraphQlParity() {
    ResponseEntity<Map<String, Object>> createdRest =
        http.post()
            .uri("/api/v1/api-keys")
            .contentType(APPLICATION_JSON)
            .body(Map.of("name", "CI runner"))
            .retrieve()
            .toEntity(JSON);

    assertThat(createdRest.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    Map<String, Object> body = createdRest.getBody();
    String id = (String) body.get("id");
    assertThat(createdRest.getHeaders().getLocation()).hasPath("/api/v1/api-keys/" + id);
    assertThat((String) body.get("secretKey")).startsWith((String) body.get("keyPrefix") + "_");

    // GET never returns secretKey and matches GraphQL field for field.
    Map<String, Object> restGet = http.get().uri("/api/v1/api-keys/{id}", id).retrieve().body(JSON);
    assertThat(restGet).doesNotContainKey("secretKey");
    Map<String, Object> gqlGet =
        graphQlData(
            Map.of(
                "query",
                "query($id: ID!) { apiKey(id: $id) " + SUMMARY_FIELDS + " }",
                "variables",
                Map.of("id", id)),
            "apiKey");
    assertThat(gqlGet).isEqualTo(restGet);

    // Create another key over GraphQL and verify list parity.
    Map<String, Object> createdGql =
        graphQlData(
            Map.of(
                "query",
                "mutation($name: String!) { createApiKey(input: { name: $name })"
                    + " { id name keyPrefix createdAt revokedAt secretKey } }",
                "variables",
                Map.of("name", "GraphQL key")),
            "createApiKey");
    assertThat((String) createdGql.get("secretKey")).startsWith("olly_live_");

    List<Map<String, Object>> restList =
        http.get().uri("/api/v1/api-keys").retrieve().body(JSON_LIST);
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> gqlList =
        (List<Map<String, Object>>)
            ((Map<String, Object>)
                    graphQl(Map.of("query", "{ apiKeys " + SUMMARY_FIELDS + " }")).get("data"))
                .get("apiKeys");
    assertThat(gqlList).isEqualTo(restList);

    // Revoke over REST; second revoke returns 409 Conflict.
    ResponseEntity<Map<String, Object>> revoked =
        http.delete().uri("/api/v1/api-keys/{id}", id).retrieve().toEntity(JSON);
    assertThat(revoked.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(revoked.getBody().get("revokedAt")).isNotNull();

    ResponseEntity<Map<String, Object>> revokedAgain =
        http.delete().uri("/api/v1/api-keys/{id}", id).retrieve().toEntity(JSON);
    assertThat(revokedAgain.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(revokedAgain.getHeaders().getContentType())
        .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
  }

  @Test
  void unknownApiKeyIsNotFoundOnBothApis() {
    String unknown = UUID.randomUUID().toString();

    ResponseEntity<Map<String, Object>> rest =
        http.get().uri("/api/v1/api-keys/{id}", unknown).retrieve().toEntity(JSON);
    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(rest.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(
            graphQlData(
                Map.of(
                    "query",
                    "query($id: ID!) { apiKey(id: $id) { id } }",
                    "variables",
                    Map.of("id", unknown)),
                "apiKey"))
        .isNull();
  }

  @Test
  void invalidCredentialDoesNotFallBackToAnonymousAndSpoofedTenantHeaderIsIgnored() {
    ResponseEntity<Map<String, Object>> badBearer =
        http.get()
            .uri("/api/v1/auth/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer olly_live_00000000_invalid")
            .retrieve()
            .toEntity(JSON);
    assertThat(badBearer.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(badBearer.getHeaders().getContentType())
        .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(badBearer.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");

    ResponseEntity<Map<String, Object>> badScheme =
        http.get()
            .uri("/api/v1/auth/me")
            .header(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpwYXNz")
            .retrieve()
            .toEntity(JSON);
    assertThat(badScheme.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

    ResponseEntity<Map<String, Object>> anonymousWithSpoofedHeader =
        http.get()
            .uri("/api/v1/auth/me")
            .header("X-Tenant-Id", UUID.randomUUID().toString())
            .retrieve()
            .toEntity(JSON);
    assertThat(anonymousWithSpoofedHeader.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(anonymousWithSpoofedHeader.getBody())
        .containsEntry("method", "anonymous")
        .containsEntry("tenantId", TenantContext.DEFAULT_TENANT_ID.toString());
  }

  private Map<String, Object> graphQl(Map<String, Object> request) {
    return http.post()
        .uri("/graphql")
        .contentType(APPLICATION_JSON)
        .body(request)
        .retrieve()
        .body(JSON);
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> graphQlData(Map<String, Object> request, String field) {
    Map<String, Object> response = graphQl(request);
    assertThat(response).doesNotContainKey("errors");
    return (Map<String, Object>) ((Map<String, Object>) response.get("data")).get(field);
  }
}
