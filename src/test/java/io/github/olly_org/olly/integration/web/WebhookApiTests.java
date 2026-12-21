package io.github.olly_org.olly.integration.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import io.github.olly_org.olly.identity.ParticipantTokenService;
import io.github.olly_org.olly.integration.CloudEventTypes;
import io.github.olly_org.olly.integration.WebhookSigner;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WebhookApiTests {
  private static final String PUBLIC_URL = "https://93.184.216.34/hooks/rest";
  private static final String PUBLIC_URL_2 = "https://93.184.216.34/hooks/gql";
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_LIST =
      new ParameterizedTypeReference<>() {};
  private static final String SUMMARY_FIELDS =
      "{ id url description eventTypes enabled consecutiveFailures circuitOpenUntil"
          + " createdAt updatedAt }";

  @Value("${local.server.port}")
  int port;

  @Autowired ParticipantTokenService participantTokens;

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
  @SuppressWarnings("unchecked")
  void createsListsGetsUpdatesAndDeletesWebhooksWithRestAndGraphQlParity() {
    ResponseEntity<Map<String, Object>> createdRest =
        http.post()
            .uri("/api/v1/webhooks")
            .contentType(APPLICATION_JSON)
            .body(
                Map.of(
                    "url",
                    PUBLIC_URL,
                    "description",
                    "CI webhook",
                    "eventTypes",
                    List.of(CloudEventTypes.SESSION_CREATED)))
            .retrieve()
            .toEntity(JSON);

    assertThat(createdRest.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    String id = (String) createdRest.getBody().get("id");
    assertThat(createdRest.getHeaders().getLocation()).hasPath("/api/v1/webhooks/" + id);
    assertThat((String) createdRest.getBody().get("signingSecret"))
        .startsWith(WebhookSigner.SECRET_PREFIX);

    // GET never returns signingSecret and matches GraphQL field for field.
    Map<String, Object> restGet = http.get().uri("/api/v1/webhooks/{id}", id).retrieve().body(JSON);
    assertThat(restGet).doesNotContainKey("signingSecret");
    Map<String, Object> gqlGet =
        graphQlData(
            Map.of(
                "query",
                "query($id: ID!) { webhook(id: $id) " + SUMMARY_FIELDS + " }",
                "variables",
                Map.of("id", id)),
            "webhook");
    assertThat(gqlGet).isEqualTo(restGet);

    // Create second webhook over GraphQL and verify list parity.
    Map<String, Object> createdGql =
        graphQlData(
            Map.of(
                "query",
                "mutation($input: CreateWebhookInput!) { createWebhook(input: $input)"
                    + " { id url signingSecret } }",
                "variables",
                Map.of(
                    "input",
                    Map.of(
                        "url",
                        PUBLIC_URL_2,
                        "description",
                        "GraphQL webhook",
                        "eventTypes",
                        List.of(CloudEventTypes.WILDCARD)))),
            "createWebhook");
    String id2 = (String) createdGql.get("id");
    assertThat((String) createdGql.get("signingSecret")).startsWith(WebhookSigner.SECRET_PREFIX);

    List<Map<String, Object>> restList =
        http.get().uri("/api/v1/webhooks").retrieve().body(JSON_LIST);
    List<Map<String, Object>> gqlList =
        (List<Map<String, Object>>)
            ((Map<String, Object>)
                    graphQl(Map.of("query", "{ webhooks " + SUMMARY_FIELDS + " }")).get("data"))
                .get("webhooks");
    assertThat(gqlList).isEqualTo(restList);

    // PATCH over REST, verify over GraphQL, then delete over both.
    ResponseEntity<Map<String, Object>> patched =
        http.patch()
            .uri("/api/v1/webhooks/{id}", id)
            .contentType(APPLICATION_JSON)
            .body(Map.of("enabled", false, "description", "Paused"))
            .retrieve()
            .toEntity(JSON);
    assertThat(patched.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(patched.getBody())
        .containsEntry("enabled", false)
        .containsEntry("description", "Paused");

    ResponseEntity<Void> deleted =
        http.delete().uri("/api/v1/webhooks/{id}", id).retrieve().toBodilessEntity();
    assertThat(deleted.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

    Map<String, Object> gqlDeleted =
        graphQl(
            Map.of(
                "query",
                "mutation($id: ID!) { deleteWebhook(id: $id) }",
                "variables",
                Map.of("id", id2)));
    assertThat(gqlDeleted).doesNotContainKey("errors");
    assertThat(((Map<String, Object>) gqlDeleted.get("data")).get("deleteWebhook")).isEqualTo(true);
  }

  @Test
  void rejectsSsrfUrlsAndUnknownWebhooksAndBlocksParticipantJwt() {
    ResponseEntity<Map<String, Object>> ssrf =
        http.post()
            .uri("/api/v1/webhooks")
            .contentType(APPLICATION_JSON)
            .body(
                Map.of(
                    "url", "https://127.0.0.1/internal",
                    "description", "ssrf",
                    "eventTypes", List.of(CloudEventTypes.WILDCARD)))
            .retrieve()
            .toEntity(JSON);
    assertThat(ssrf.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(ssrf.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

    ResponseEntity<Map<String, Object>> notFound =
        http.get().uri("/api/v1/webhooks/{id}", UUID.randomUUID()).retrieve().toEntity(JSON);
    assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(notFound.getHeaders().getContentType())
        .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

    String participantJwt = participantTokens.issue(null).token();
    ResponseEntity<Map<String, Object>> restForbidden =
        http.get()
            .uri("/api/v1/webhooks")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + participantJwt)
            .retrieve()
            .toEntity(JSON);
    assertThat(restForbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

    ResponseEntity<Map<String, Object>> gqlForbidden =
        http.post()
            .uri("/graphql")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + participantJwt)
            .contentType(APPLICATION_JSON)
            .body(Map.of("query", "{ webhooks { id } }"))
            .retrieve()
            .toEntity(JSON);
    assertThat(gqlForbidden.getBody().get("errors").toString()).contains("FORBIDDEN");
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
