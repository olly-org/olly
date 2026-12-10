package io.github.olly_org.olly.voting.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import java.util.Collections;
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
class TallyApiTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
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
  void countsEachParticipantsLatestVoteTheSameOnBothApis() {
    String id = createPoll();
    open(id);
    UUID alice = UUID.randomUUID();
    UUID bob = UUID.randomUUID();
    awaitAccepted(id, alice, "1");
    awaitAccepted(id, bob, "1");
    awaitAccepted(id, alice, "2");

    await()
        .untilAsserted(() ->
            assertThat(getTally(id).getBody())
                .containsEntry("counts", Map.of("1", 1, "2", 1, "3", 0)));
    Map<String, Object> rest = getTally(id).getBody();

    assertThat(rest).containsEntry("interactionId", id).containsKey("seq");
    assertThat(graphQlTally(id)).isEqualTo(Map.of("data", Map.of("tally", rest)));
  }

  @Test
  void hasNoTallyBeforeOpeningOrForUnknownInteractions() {
    String draft = createPoll();
    String unknown = UUID.randomUUID().toString();

    ResponseEntity<Map<String, Object>> rest = getTally(draft);

    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(rest.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(rest.getBody()).containsEntry("title", "Tally not found");
    assertThat(getTally(unknown).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(graphQlTally(draft))
        .isEqualTo(Map.of("data", Collections.singletonMap("tally", null)));
  }

  private String createPoll() {
    String sessionId =
        (String)
            http.post()
                .uri("/api/v1/sessions")
                .contentType(APPLICATION_JSON)
                .body(Map.of("kind", "poll"))
                .retrieve()
                .body(JSON)
                .get("id");
    return (String)
        http.post()
            .uri("/api/v1/sessions/{id}/interactions", sessionId)
            .contentType(APPLICATION_JSON)
            .body(
                Map.of(
                    "kind",
                    "poll",
                    "definition",
                    Map.of("question", "Best colour?", "options", List.of("Red", "Blue", "Green"))))
            .retrieve()
            .body(JSON)
            .get("id");
  }

  private void open(String id) {
    http.post().uri("/api/v1/interactions/{id}/open", id).retrieve().toBodilessEntity();
  }

  /** Voting learns of the open asynchronously, so the first vote may need a retry. */
  private void awaitAccepted(String id, UUID participant, String choice) {
    String voteId = UUID.randomUUID().toString();
    await()
        .untilAsserted(() ->
            assertThat(
                    http.post()
                        .uri("/api/v1/interactions/{id}/votes", id)
                        .contentType(APPLICATION_JSON)
                        .body(
                            Map.of(
                                "voteId", voteId, "participantId", participant, "choice", choice))
                        .retrieve()
                        .toBodilessEntity()
                        .getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED));
  }

  private ResponseEntity<Map<String, Object>> getTally(String id) {
    return http.get().uri("/api/v1/interactions/{id}/tally", id).retrieve().toEntity(JSON);
  }

  private Map<String, Object> graphQlTally(String id) {
    return http.post()
        .uri("/graphql")
        .contentType(APPLICATION_JSON)
        .body(
            Map.of(
                "query",
                "query($id: ID!) { tally(interactionId: $id) { interactionId seq counts } }",
                "variables",
                Map.of("id", id)))
        .retrieve()
        .body(JSON);
  }
}
