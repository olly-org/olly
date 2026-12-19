package io.github.olly_org.olly.room.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import io.github.olly_org.olly.room.RoomGame;
import io.github.olly_org.olly.room.TestCounterRoomGame;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.session.SessionType;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RoomApiTests.TestGameConfiguration.class)
class RoomApiTests {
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
  void opensJoinsResumesAndSendsInputsWithRestAndGraphQlParity() {
    Map<String, Object> session = createSession("acme.counter");
    String sessionId = (String) session.get("id");
    String joinCode = (String) session.get("joinCode");

    ResponseEntity<Map<String, Object>> openedResponse =
        http.post().uri("/api/v1/sessions/{id}/room", sessionId).retrieve().toEntity(JSON);
    assertThat(openedResponse.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    Map<String, Object> opened = openedResponse.getBody();
    String roomId = (String) opened.get("roomId");
    String hostToken = (String) opened.get("hostToken");
    assertThat(openedResponse.getHeaders().getLocation()).hasPath("/api/v1/rooms/" + roomId);

    // Join Alice over REST and Bob over GraphQL.
    Map<String, Object> alice =
        http.post()
            .uri("/api/v1/rooms/join")
            .contentType(APPLICATION_JSON)
            .body(Map.of("joinCode", joinCode, "displayName", "Alice"))
            .retrieve()
            .body(JSON);
    String aliceToken = (String) alice.get("resumeToken");

    Map<String, Object> bob =
        graphQlData(
            Map.of(
                "query",
                "mutation($input: JoinRoomInput!) { joinRoom(input: $input) {"
                    + " roomId sessionId participantId displayName resumeToken version nextDeadline view } }",
                "variables",
                Map.of("input", Map.of("joinCode", joinCode, "displayName", "Bob"))),
            "joinRoom");
    String bobToken = (String) bob.get("resumeToken");

    // Room summary matches between REST and GraphQL.
    Map<String, Object> restSummary =
        http.get().uri("/api/v1/rooms/{id}", roomId).retrieve().body(JSON);
    Map<String, Object> restBySession =
        http.get().uri("/api/v1/sessions/{id}/room", sessionId).retrieve().body(JSON);
    Map<String, Object> gqlSummary =
        graphQlData(
            Map.of(
                "query",
                "query($id: ID!) { room(id: $id) {"
                    + " roomId sessionId kind version participantCount nextDeadline } }",
                "variables",
                Map.of("id", roomId)),
            "room");
    Map<String, Object> gqlBySession =
        graphQlData(
            Map.of(
                "query",
                "query($id: ID!) { roomBySession(sessionId: $id) {"
                    + " roomId sessionId kind version participantCount nextDeadline } }",
                "variables",
                Map.of("id", sessionId)),
            "roomBySession");
    assertThat(restSummary).isEqualTo(restBySession).isEqualTo(gqlSummary).isEqualTo(gqlBySession);
    assertThat(restSummary).containsEntry("participantCount", 2);

    // Resume returns identical payloads across REST and GraphQL and preserves player-only views.
    Map<String, Object> restResume =
        http.post()
            .uri("/api/v1/rooms/{id}/resume", roomId)
            .contentType(APPLICATION_JSON)
            .body(Map.of("token", aliceToken))
            .retrieve()
            .body(JSON);
    Map<String, Object> gqlResume =
        graphQlData(
            Map.of(
                "query",
                "mutation($roomId: ID!, $token: String!) { resumeRoom(roomId: $roomId, token: $token) {"
                    + " roomId sessionId role participantId displayName version nextDeadline view } }",
                "variables",
                Map.of("roomId", roomId, "token", aliceToken)),
            "resumeRoom");
    assertThat(restResume).isEqualTo(gqlResume);
    assertThat((Map<String, Object>) restResume.get("view"))
        .containsEntry("yourSecret", "secret-Alice");

    // Submit score input using Idempotency-Key header on REST, and verify GraphQL view parity +
    // leaderboard.
    String inputKey = UUID.randomUUID().toString();
    Map<String, Object> scored =
        http.post()
            .uri("/api/v1/rooms/{id}/inputs", roomId)
            .header("X-Room-Token", bobToken)
            .header("Idempotency-Key", inputKey)
            .contentType(APPLICATION_JSON)
            .body(Map.of("kind", "score", "payload", Map.of("points", 300)))
            .retrieve()
            .body(JSON);
    Map<String, Object> gqlView =
        graphQlData(
            Map.of(
                "query",
                "query($roomId: ID!, $token: String!) { roomView(roomId: $roomId, token: $token) {"
                    + " roomId version nextDeadline view } }",
                "variables",
                Map.of("roomId", roomId, "token", bobToken)),
            "roomView");
    assertThat(scored).isEqualTo(gqlView);

    List<Map<String, Object>> board =
        http.get().uri("/api/v1/sessions/{id}/leaderboard", sessionId).retrieve().body(JSON_LIST);
    assertThat(board).hasSize(1);
    assertThat(board.getFirst())
        .containsEntry("participantId", bob.get("participantId"))
        .containsEntry("score", 300)
        .containsEntry("rank", 1);

    // Host triggers a short real-time deadline via GraphQL and scheduled tick advances the room.
    graphQlData(
        Map.of(
            "query",
            "mutation($input: SendRoomInput!) { sendRoomInput(input: $input) { roomId version nextDeadline view } }",
            "variables",
            Map.of(
                "input",
                Map.of(
                    "roomId",
                    roomId,
                    "token",
                    hostToken,
                    "inputId",
                    UUID.randomUUID().toString(),
                    "kind",
                    "start_timer",
                    "payload",
                    Map.of("durationMillis", 100)))),
        "sendRoomInput");

    await()
        .untilAsserted(() -> {
          Map<String, Object> hostView =
              http.get()
                  .uri("/api/v1/rooms/{id}/view", roomId)
                  .header("X-Room-Token", hostToken)
                  .retrieve()
                  .body(JSON);
          assertThat((Map<String, Object>) hostView.get("view")).containsEntry("phase", "EXPIRED");
        });
  }

  @Test
  void reportsErrorsConsistentlyAcrossRestAndGraphQl() {
    Map<String, Object> pollSession = createSession("poll");
    ResponseEntity<Map<String, Object>> unsupported =
        http.post()
            .uri("/api/v1/sessions/{id}/room", pollSession.get("id"))
            .retrieve()
            .toEntity(JSON);
    assertThat(unsupported.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

    Map<String, Object> promptSession = createSession("acme.counter");
    Map<String, Object> opened =
        http.post()
            .uri("/api/v1/sessions/{id}/room", promptSession.get("id"))
            .retrieve()
            .body(JSON);
    String roomId = (String) opened.get("roomId");

    // Duplicate room for the same session is 409 Conflict.
    ResponseEntity<Map<String, Object>> duplicate =
        http.post()
            .uri("/api/v1/sessions/{id}/room", promptSession.get("id"))
            .retrieve()
            .toEntity(JSON);
    assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

    // Bad token is 401 on REST and UNAUTHORIZED on GraphQL.
    ResponseEntity<Map<String, Object>> badToken =
        http.post()
            .uri("/api/v1/rooms/{id}/resume", roomId)
            .contentType(APPLICATION_JSON)
            .body(Map.of("token", "not-valid"))
            .retrieve()
            .toEntity(JSON);
    assertThat(badToken.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(badToken.getHeaders().getContentType())
        .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    Map<String, Object> gqlBadToken =
        graphQl(
            Map.of(
                "query",
                "mutation($id: ID!) { resumeRoom(roomId: $id, token: \"not-valid\") { role } }",
                "variables",
                Map.of("id", roomId)));
    assertThat(gqlBadToken.get("errors").toString()).contains("UNAUTHORIZED");

    // Unknown room returns 404 on REST and null on GraphQL query.
    String unknown = UUID.randomUUID().toString();
    assertThat(
            http.get()
                .uri("/api/v1/rooms/{id}", unknown)
                .retrieve()
                .toBodilessEntity()
                .getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(
            graphQlData(
                Map.of(
                    "query",
                    "query($id: ID!) { room(id: $id) { roomId } }",
                    "variables",
                    Map.of("id", unknown)),
                "room"))
        .isNull();
  }

  private Map<String, Object> createSession(String kind) {
    return http.post()
        .uri("/api/v1/sessions")
        .contentType(APPLICATION_JSON)
        .body(Map.of("kind", kind))
        .retrieve()
        .body(JSON);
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

  @TestConfiguration
  static class TestGameConfiguration {
    static final SessionKind COUNTER = new SessionKind("acme.counter");

    @Bean
    SessionType testCounterSessionType() {
      return new SessionType() {
        @Override
        public SessionKind kind() {
          return COUNTER;
        }

        @Override
        public String displayName() {
          return "Counter";
        }
      };
    }

    @Bean
    RoomGame<?> testCounterRoomGame() {
      return new TestCounterRoomGame(COUNTER);
    }
  }
}
