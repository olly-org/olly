package io.github.olly_org.olly.voting.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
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

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "olly.voting.close-grace=100ms")
class QuizAndLeaderboardApiTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_LIST =
      new ParameterizedTypeReference<>() {};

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
  @SuppressWarnings("unchecked")
  void hidesCorrectAnswerUntilCloseThenScoresAndUpdatesLeaderboardOnBothApis() throws Exception {
    String sessionId = createQuizSession();
    Map<String, Object> created =
        http.post()
            .uri("/api/v1/sessions/{id}/interactions", sessionId)
            .contentType(APPLICATION_JSON)
            .body(
                Map.of(
                    "kind",
                    "quiz",
                    "definition",
                    Map.of(
                        "question",
                        "Capital of Japan?",
                        "options",
                        List.of("Osaka", "Tokyo", "Kyoto"),
                        "correctOption",
                        "2")))
            .retrieve()
            .body(JSON);
    String quizId = (String) created.get("id");

    // Draft hides correctOption on both REST and GraphQL.
    assertThat((Map<String, Object>) created.get("definition")).doesNotContainKey("correctOption");
    assertThat(graphQlDefinition(quizId)).doesNotContainKey("correctOption");

    Map<String, Object> opened =
        http.post().uri("/api/v1/interactions/{id}/open", quizId).retrieve().body(JSON);
    assertThat((Map<String, Object>) opened.get("definition")).doesNotContainKey("correctOption");
    assertThat(graphQlDefinition(quizId)).doesNotContainKey("correctOption");

    UUID fast = UUID.randomUUID();
    UUID slow = UUID.randomUUID();
    UUID wrong = UUID.randomUUID();
    awaitAccepted(quizId, fast, "2");
    Thread.sleep(150);
    awaitAccepted(quizId, slow, "2");
    awaitAccepted(quizId, wrong, "1");

    Map<String, Object> closed =
        http.post().uri("/api/v1/interactions/{id}/close", quizId).retrieve().body(JSON);
    assertThat((Map<String, Object>) closed.get("definition")).containsEntry("correctOption", "2");
    assertThat(graphQlDefinition(quizId)).containsEntry("correctOption", "2");

    await().until(() -> getResult(quizId).getStatusCode() == HttpStatus.OK);
    Map<String, Object> result = getResult(quizId).getBody();
    assertThat(result)
        .containsEntry("counts", Map.of("1", 1, "2", 2, "3", 0))
        .containsEntry("winners", List.of("2"));

    await().until(() -> !getLeaderboard(sessionId).getBody().isEmpty());
    List<Map<String, Object>> restBoard = getLeaderboard(sessionId).getBody();
    assertThat(restBoard).hasSize(2);
    assertThat(restBoard.get(0))
        .containsEntry("participantId", fast.toString())
        .containsEntry("rank", 1);
    assertThat(restBoard.get(1))
        .containsEntry("participantId", slow.toString())
        .containsEntry("rank", 2);
    int fastScore = ((Number) restBoard.get(0).get("score")).intValue();
    int slowScore = ((Number) restBoard.get(1).get("score")).intValue();
    assertThat(fastScore).isGreaterThan(slowScore).isLessThanOrEqualTo(1000);
    assertThat(slowScore).isGreaterThanOrEqualTo(500);

    assertThat(graphQlLeaderboard(sessionId, null))
        .isEqualTo(Map.of("data", Map.of("leaderboard", restBoard)));
    assertThat(graphQlLeaderboard(sessionId, 1))
        .isEqualTo(Map.of("data", Map.of("leaderboard", List.of(restBoard.get(0)))));
  }

  @Test
  void rejectsUnknownSessionAndInvalidLimitOnBothApis() {
    String unknown = UUID.randomUUID().toString();
    ResponseEntity<Map<String, Object>> missing =
        http.get().uri("/api/v1/sessions/{id}/leaderboard", unknown).retrieve().toEntity(JSON);
    assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(missing.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(missing.getBody()).containsEntry("title", "Session not found");
    assertThat(graphQlLeaderboard(unknown, null).get("errors").toString()).contains("NOT_FOUND");

    String sessionId = createQuizSession();
    ResponseEntity<Map<String, Object>> badLimit =
        http.get()
            .uri("/api/v1/sessions/{id}/leaderboard?limit=0", sessionId)
            .retrieve()
            .toEntity(JSON);
    assertThat(badLimit.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(graphQlLeaderboard(sessionId, 0).get("errors").toString()).contains("BAD_REQUEST");
  }

  private String createQuizSession() {
    return (String)
        http.post()
            .uri("/api/v1/sessions")
            .contentType(APPLICATION_JSON)
            .body(Map.of("kind", "quiz"))
            .retrieve()
            .body(JSON)
            .get("id");
  }

  private void awaitAccepted(String interactionId, UUID participantId, String choice) {
    UUID voteId = UUID.randomUUID();
    await()
        .until(() ->
            http.post()
                    .uri("/api/v1/interactions/{id}/votes", interactionId)
                    .contentType(APPLICATION_JSON)
                    .body(
                        Map.of("voteId", voteId, "participantId", participantId, "choice", choice))
                    .retrieve()
                    .toBodilessEntity()
                    .getStatusCode()
                == HttpStatus.ACCEPTED);
  }

  private ResponseEntity<Map<String, Object>> getResult(String id) {
    return http.get().uri("/api/v1/interactions/{id}/result", id).retrieve().toEntity(JSON);
  }

  private ResponseEntity<List<Map<String, Object>>> getLeaderboard(String sessionId) {
    return http.get()
        .uri("/api/v1/sessions/{id}/leaderboard", sessionId)
        .retrieve()
        .toEntity(JSON_LIST);
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> graphQlDefinition(String interactionId) {
    Map<String, Object> response =
        http.post()
            .uri("/graphql")
            .contentType(APPLICATION_JSON)
            .body(
                Map.of(
                    "query",
                    "query($id: ID!) { interaction(id: $id) { definition } }",
                    "variables",
                    Map.of("id", interactionId)))
            .retrieve()
            .body(JSON);
    assertThat(response).doesNotContainKey("errors");
    Map<String, Object> interaction =
        (Map<String, Object>) ((Map<String, Object>) response.get("data")).get("interaction");
    return (Map<String, Object>) interaction.get("definition");
  }

  private Map<String, Object> graphQlLeaderboard(String sessionId, Integer limit) {
    Map<String, Object> variables =
        limit == null
            ? Map.of("sessionId", sessionId)
            : Map.of("sessionId", sessionId, "limit", limit);
    return http.post()
        .uri("/graphql")
        .contentType(APPLICATION_JSON)
        .body(
            Map.of(
                "query",
                "query($sessionId: ID!, $limit: Int) {"
                    + " leaderboard(sessionId: $sessionId, limit: $limit) {"
                    + " participantId score rank } }",
                "variables",
                variables))
        .retrieve()
        .body(JSON);
  }
}
