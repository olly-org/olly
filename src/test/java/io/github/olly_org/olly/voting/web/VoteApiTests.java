package io.github.olly_org.olly.voting.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import io.github.olly_org.olly.voting.ingest.Vote;
import io.github.olly_org.olly.voting.ingest.VoteLog;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class VoteApiTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final String CAST_VOTE =
      "mutation($input: CastVoteInput!) { castVote(input: $input) { voteId } }";

  @Value("${local.server.port}")
  int port;

  @Autowired VoteLog log;

  private final List<Vote> appended = new CopyOnWriteArrayList<>();
  private VoteLog.Subscription subscription;
  private RestClient http;

  @BeforeEach
  void setUp() {
    http =
        RestClient.builder()
            .baseUrl("http://localhost:" + port)
            .defaultStatusHandler(status -> true, (request, response) -> {})
            .build();
    subscription = log.subscribe(appended::add);
  }

  @AfterEach
  void tearDown() {
    subscription.close();
  }

  @Test
  void acceptsVotesOverRestAndGraphQlAlike() {
    String id = openPoll();
    UUID participant = UUID.randomUUID();
    String restVoteId = UUID.randomUUID().toString();
    String graphQlVoteId = UUID.randomUUID().toString();

    ResponseEntity<Map<String, Object>> rest = postVote(id, restVoteId, participant, "1");
    Map<String, Object> graphQl = castVote(id, graphQlVoteId, participant, "2");

    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(rest.getBody()).isEqualTo(Map.of("voteId", restVoteId));
    assertThat(graphQl)
        .isEqualTo(Map.of("data", Map.of("castVote", Map.of("voteId", graphQlVoteId))));
    assertThat(appended)
        .filteredOn(vote -> vote.interactionId().toString().equals(id))
        .extracting(vote -> vote.voteId().toString(), Vote::participantId, Vote::choice)
        .containsExactly(
            tuple(restVoteId, participant, "1"), tuple(graphQlVoteId, participant, "2"));
  }

  @Test
  void countsAResentVoteOnceOnEitherApi() {
    String id = openPoll();
    UUID participant = UUID.randomUUID();
    String voteId = UUID.randomUUID().toString();

    ResponseEntity<Map<String, Object>> first = postVote(id, voteId, participant, "1");
    ResponseEntity<Map<String, Object>> again = postVote(id, voteId, participant, "1");
    Map<String, Object> overGraphQl = castVote(id, voteId, participant, "1");

    assertThat(first.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(again.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(overGraphQl).doesNotContainKey("errors");
    assertThat(appended).filteredOn(vote -> vote.voteId().toString().equals(voteId)).hasSize(1);
  }

  @Test
  void rejectsVotesUntilOpenAndAfterClose() {
    String id = createPoll();
    UUID participant = UUID.randomUUID();

    ResponseEntity<Map<String, Object>> draft =
        postVote(id, UUID.randomUUID().toString(), participant, "1");
    assertThat(draft.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    assertThat(draft.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(draft.getBody()).containsEntry("title", "Interaction not open");
    assertThat(
            castVote(id, UUID.randomUUID().toString(), participant, "1").get("errors").toString())
        .contains("BAD_REQUEST", "isn't open");

    open(id);
    awaitAccepting(id);
    http.post().uri("/api/v1/interactions/{id}/close", id).retrieve().toBodilessEntity();

    await()
        .untilAsserted(() ->
            assertThat(postVote(id, UUID.randomUUID().toString(), participant, "1").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT));
    assertThat(
            castVote(id, UUID.randomUUID().toString(), participant, "1").get("errors").toString())
        .contains("BAD_REQUEST", "isn't open");
  }

  @Test
  void rejectsChoicesThePollDoesNotOfferOnBothApis() {
    String id = openPoll();
    UUID participant = UUID.randomUUID();

    ResponseEntity<Map<String, Object>> rest =
        postVote(id, UUID.randomUUID().toString(), participant, "Red");
    Map<String, Object> graphQl = castVote(id, UUID.randomUUID().toString(), participant, "9");

    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(rest.getBody()).containsEntry("title", "Invalid vote");
    assertThat((String) rest.getBody().get("detail")).contains("Choice 'Red'");
    assertThat(graphQl.get("errors").toString()).contains("BAD_REQUEST", "Choice '9'");
    assertThat(appended).noneMatch(vote -> vote.interactionId().toString().equals(id));
  }

  @Test
  void rejectsVotesMissingFields() {
    String id = openPoll();

    ResponseEntity<Map<String, Object>> response =
        http.post()
            .uri("/api/v1/interactions/{id}/votes", id)
            .contentType(APPLICATION_JSON)
            .body(Map.of("voteId", UUID.randomUUID().toString(), "choice", "1"))
            .retrieve()
            .toEntity(JSON);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    assertThat(response.getHeaders().getContentType())
        .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
  }

  private String openPoll() {
    String id = createPoll();
    open(id);
    awaitAccepting(id);
    return id;
  }

  /** Voting learns of the open asynchronously, just after it commits. */
  private void awaitAccepting(String id) {
    UUID probe = UUID.randomUUID();
    await()
        .untilAsserted(() ->
            assertThat(postVote(id, UUID.randomUUID().toString(), probe, "1").getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED));
    appended.removeIf(vote -> vote.participantId().equals(probe));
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
                    Map.of("question", "Best colour?", "options", List.of("Red", "Blue"))))
            .retrieve()
            .body(JSON)
            .get("id");
  }

  private void open(String id) {
    http.post().uri("/api/v1/interactions/{id}/open", id).retrieve().toBodilessEntity();
  }

  private ResponseEntity<Map<String, Object>> postVote(
      String interactionId, String voteId, UUID participantId, String choice) {
    return http.post()
        .uri("/api/v1/interactions/{id}/votes", interactionId)
        .contentType(APPLICATION_JSON)
        .body(Map.of("voteId", voteId, "participantId", participantId, "choice", choice))
        .retrieve()
        .toEntity(JSON);
  }

  private Map<String, Object> castVote(
      String interactionId, String voteId, UUID participantId, String choice) {
    return http.post()
        .uri("/graphql")
        .contentType(APPLICATION_JSON)
        .body(
            Map.of(
                "query",
                CAST_VOTE,
                "variables",
                Map.of(
                    "input",
                    Map.of(
                        "interactionId",
                        interactionId,
                        "voteId",
                        voteId,
                        "participantId",
                        participantId,
                        "choice",
                        choice))))
        .retrieve()
        .body(JSON);
  }
}
