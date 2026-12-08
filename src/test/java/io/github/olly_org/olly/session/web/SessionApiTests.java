package io.github.olly_org.olly.session.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SessionApiTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final String FIELDS = "{ id joinCode kind state createdAt }";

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
  void createsASessionOverRest() {
    ResponseEntity<Map<String, Object>> response = postSession(Map.of("kind", "poll"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody()).containsEntry("kind", "poll").containsEntry("state", "OPEN");
    assertThat(response.getHeaders().getLocation())
        .hasPath("/api/v1/sessions/" + response.getBody().get("id"));
  }

  @Test
  void sessionCreatedOverRestReadsTheSameOverGraphQl() {
    Map<String, Object> created = postSession(Map.of("kind", "quiz")).getBody();

    assertThat(graphQlData(readQuery((String) created.get("id")), "session")).isEqualTo(created);
  }

  @Test
  void sessionCreatedOverGraphQlReadsTheSameOverRest() {
    Map<String, Object> created =
        graphQlData(
            Map.of(
                "query",
                "mutation($kind: String!) { createSession(input: {kind: $kind}) " + FIELDS + " }",
                "variables",
                Map.of("kind", "poll")),
            "createSession");

    assertThat(getSession((String) created.get("id")).getBody()).isEqualTo(created);
  }

  @Test
  void findsAnOpenSessionByJoinCodeOverGraphQl() {
    Map<String, Object> created = postSession(Map.of("kind", "poll")).getBody();

    Map<String, Object> found =
        graphQlData(
            Map.of(
                "query",
                "query($code: String!) { sessionByJoinCode(code: $code) " + FIELDS + " }",
                "variables",
                Map.of("code", created.get("joinCode"))),
            "sessionByJoinCode");

    assertThat(found).isEqualTo(created);
  }

  @Test
  void listsSessionKindsTheSameOnBothApis() {
    List<Map<String, Object>> rest =
        http.get()
            .uri("/api/v1/session-kinds")
            .retrieve()
            .body(new ParameterizedTypeReference<>() {});
    Map<?, ?> data =
        (Map<?, ?>) graphQl(Map.of("query", "{ sessionKinds { id displayName } }")).get("data");

    assertThat(rest).extracting(kind -> kind.get("id")).containsExactly("poll", "prompt", "quiz");
    assertThat(data.get("sessionKinds")).isEqualTo(rest);
  }

  @Test
  void unknownSessionIsNotFoundOnBothApis() {
    UUID unknown = UUID.randomUUID();

    ResponseEntity<Map<String, Object>> rest = getSession(unknown.toString());

    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(rest.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(rest.getBody()).containsEntry("title", "Session not found");
    assertThat(graphQlData(readQuery(unknown.toString()), "session")).isNull();
  }

  @Test
  void unknownKindIsABadRequestOnBothApis() {
    ResponseEntity<Map<String, Object>> rest = postSession(Map.of("kind", "acme.bingo"));
    Map<String, Object> graphQl =
        graphQl(
            Map.of("query", "mutation { createSession(input: {kind: \"acme.bingo\"}) { id } }"));

    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat((String) rest.getBody().get("detail")).contains("Available: poll, prompt, quiz");
    assertThat(graphQl.get("errors").toString()).contains("Available: poll, prompt, quiz");
  }

  @Test
  void malformedKindIsABadRequest() {
    assertThat(postSession(Map.of("kind", "Not A Kind")).getStatusCode())
        .isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(postSession(Map.of()).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
  }

  @Test
  void rejectsUnsupportedApiVersion() {
    assertThat(
            http.get()
                .uri("/api/v2/session-kinds")
                .retrieve()
                .toBodilessEntity()
                .getStatusCode()
                .is4xxClientError())
        .isTrue();
  }

  private ResponseEntity<Map<String, Object>> postSession(Map<String, Object> body) {
    return http.post()
        .uri("/api/v1/sessions")
        .contentType(APPLICATION_JSON)
        .body(body)
        .retrieve()
        .toEntity(JSON);
  }

  private ResponseEntity<Map<String, Object>> getSession(String id) {
    return http.get().uri("/api/v1/sessions/{id}", id).retrieve().toEntity(JSON);
  }

  private static Map<String, Object> readQuery(String id) {
    return Map.of(
        "query",
        "query($id: ID!) { session(id: $id) " + FIELDS + " }",
        "variables",
        Map.of("id", id));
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
