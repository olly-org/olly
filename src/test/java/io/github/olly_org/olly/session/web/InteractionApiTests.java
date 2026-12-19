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
class InteractionApiTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_LIST =
      new ParameterizedTypeReference<>() {};
  private static final String FIELDS =
      "{ id sessionId kind state definition createdAt openedAt closedAt }";
  private static final Map<String, Object> POLL =
      Map.of("question", "Best colour?", "options", List.of("Red", "Blue"));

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
  void createsAPollOverRest() {
    String sessionId = createSession();

    ResponseEntity<Map<String, Object>> response = postInteraction(sessionId, "poll", POLL);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody())
        .containsEntry("sessionId", sessionId)
        .containsEntry("kind", "poll")
        .containsEntry("state", "DRAFT")
        .containsEntry("openedAt", null)
        .containsEntry(
            "definition",
            Map.of(
                "question",
                "Best colour?",
                "options",
                List.of(Map.of("id", "1", "label", "Red"), Map.of("id", "2", "label", "Blue"))));
    assertThat(response.getHeaders().getLocation())
        .hasPath("/api/v1/interactions/" + response.getBody().get("id"));
  }

  @Test
  void interactionCreatedOverRestReadsTheSameOverGraphQl() {
    Map<String, Object> created = postInteraction(createSession(), "poll", POLL).getBody();

    assertThat(graphQlData(readQuery((String) created.get("id")), "interaction"))
        .isEqualTo(created);
  }

  @Test
  void interactionCreatedOverGraphQlReadsTheSameOverRest() {
    Map<String, Object> created =
        graphQlData(
            Map.of(
                "query",
                "mutation($input: CreateInteractionInput!) { createInteraction(input: $input) "
                    + FIELDS
                    + " }",
                "variables",
                Map.of(
                    "input",
                    Map.of("sessionId", createSession(), "kind", "poll", "definition", POLL))),
            "createInteraction");

    assertThat(getInteraction((String) created.get("id")).getBody()).isEqualTo(created);
  }

  @Test
  void opensOverRestAndClosesOverGraphQl() {
    String id = (String) postInteraction(createSession(), "poll", POLL).getBody().get("id");

    Map<String, Object> opened =
        http.post().uri("/api/v1/interactions/{id}/open", id).retrieve().body(JSON);
    Map<String, Object> closed =
        graphQlData(
            Map.of(
                "query",
                "mutation($id: ID!) { closeInteraction(id: $id) " + FIELDS + " }",
                "variables",
                Map.of("id", id)),
            "closeInteraction");

    assertThat(opened).containsEntry("state", "OPEN");
    assertThat(opened.get("openedAt")).isNotNull();
    assertThat(closed).containsEntry("state", "CLOSED");
    assertThat(closed.get("openedAt")).isEqualTo(opened.get("openedAt"));
    assertThat(getInteraction(id).getBody()).isEqualTo(closed);
  }

  @Test
  void listsASessionsInteractionsTheSameOnBothApis() {
    String sessionId = createSession();
    postInteraction(sessionId, "poll", POLL);
    postInteraction(
        sessionId,
        "poll",
        Map.of("question", "Tea or coffee?", "options", List.of("Tea", "Coffee")));

    List<Map<String, Object>> rest =
        http.get().uri("/api/v1/sessions/{id}/interactions", sessionId).retrieve().body(JSON_LIST);
    Map<String, Object> session =
        graphQlData(
            Map.of(
                "query",
                "query($id: ID!) { session(id: $id) { interactions " + FIELDS + " } }",
                "variables",
                Map.of("id", sessionId)),
            "session");

    assertThat(rest)
        .extracting(
            interaction -> (Object) ((Map<?, ?>) interaction.get("definition")).get("question"))
        .containsExactly("Best colour?", "Tea or coffee?");
    assertThat(session.get("interactions")).isEqualTo(rest);
  }

  @Test
  void listsInteractionKindsTheSameOnBothApis() {
    List<Map<String, Object>> rest =
        http.get().uri("/api/v1/interaction-kinds").retrieve().body(JSON_LIST);
    Map<?, ?> data =
        (Map<?, ?>) graphQl(Map.of("query", "{ interactionKinds { id displayName } }")).get("data");

    assertThat(rest)
        .containsExactly(
            Map.of("id", "poll", "displayName", "Poll"),
            Map.of("id", "quiz", "displayName", "Quiz"));
    assertThat(data.get("interactionKinds")).isEqualTo(rest);
  }

  @Test
  void unknownInteractionOrSessionIsNotFound() {
    String unknown = UUID.randomUUID().toString();

    ResponseEntity<Map<String, Object>> rest = getInteraction(unknown);

    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(rest.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(rest.getBody()).containsEntry("title", "Interaction not found");
    assertThat(graphQlData(readQuery(unknown), "interaction")).isNull();
    assertThat(postInteraction(unknown, "poll", POLL).getBody())
        .containsEntry("status", 404)
        .containsEntry("title", "Session not found");
    assertThat(
            http.get()
                .uri("/api/v1/sessions/{id}/interactions", unknown)
                .retrieve()
                .toBodilessEntity()
                .getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void invalidKindOrDefinitionIsABadRequestOnBothApis() {
    String sessionId = createSession();

    ResponseEntity<Map<String, Object>> unknownKind =
        postInteraction(sessionId, "acme.bingo", POLL);
    ResponseEntity<Map<String, Object>> badDefinition =
        postInteraction(
            sessionId, "poll", Map.of("question", "Only one?", "options", List.of("a")));
    Map<String, Object> graphQl =
        graphQl(
            Map.of(
                "query",
                "mutation($input: CreateInteractionInput!) { createInteraction(input: $input) { id } }",
                "variables",
                Map.of(
                    "input",
                    Map.of("sessionId", sessionId, "kind", "poll", "definition", List.of()))));

    assertThat(unknownKind.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat((String) unknownKind.getBody().get("detail")).contains("Available: poll, quiz");
    assertThat(badDefinition.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(badDefinition.getBody()).containsEntry("title", "Invalid interaction definition");
    assertThat(graphQl.get("errors").toString()).contains("BAD_REQUEST");
  }

  @Test
  void invalidTransitionIsAConflict() {
    String id = (String) postInteraction(createSession(), "poll", POLL).getBody().get("id");

    ResponseEntity<Map<String, Object>> rest =
        http.post().uri("/api/v1/interactions/{id}/close", id).retrieve().toEntity(JSON);

    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat((String) rest.getBody().get("detail")).contains("is DRAFT and can't become CLOSED");
  }

  private String createSession() {
    return (String)
        http.post()
            .uri("/api/v1/sessions")
            .contentType(APPLICATION_JSON)
            .body(Map.of("kind", "poll"))
            .retrieve()
            .body(JSON)
            .get("id");
  }

  private ResponseEntity<Map<String, Object>> postInteraction(
      String sessionId, String kind, Object definition) {
    return http.post()
        .uri("/api/v1/sessions/{id}/interactions", sessionId)
        .contentType(APPLICATION_JSON)
        .body(Map.of("kind", kind, "definition", definition))
        .retrieve()
        .toEntity(JSON);
  }

  private ResponseEntity<Map<String, Object>> getInteraction(String id) {
    return http.get().uri("/api/v1/interactions/{id}", id).retrieve().toEntity(JSON);
  }

  private static Map<String, Object> readQuery(String id) {
    return Map.of(
        "query",
        "query($id: ID!) { interaction(id: $id) " + FIELDS + " }",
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
