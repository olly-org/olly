package io.github.olly_org.olly.voting.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import io.github.olly_org.olly.voting.ingest.Vote;
import io.github.olly_org.olly.voting.ingest.VoteLog;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "olly.voting.close-grace=300ms")
class ResultApiTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final int VOTER_THREADS = 8;
  private static final int PARTICIPANTS_PER_THREAD = 40;
  private static final int PARTICIPANTS = VOTER_THREADS * PARTICIPANTS_PER_THREAD;

  @Value("${local.server.port}")
  int port;

  @Autowired VoteLog log;

  private RestClient http;

  @BeforeEach
  void setUp() {
    http =
        RestClient.builder()
            .baseUrl("http://localhost:" + port)
            .defaultStatusHandler(status -> true, (request, response) -> {})
            .build();
  }

  /**
   * Participants keep voting and changing their votes while the interaction closes. The saved
   * result must equal a recount of the logged votes received by the close, and no vote sent after
   * the close returned may count.
   */
  @RepeatedTest(3)
  void savedResultMatchesARecountOfTheVotesReceivedByTheClose() throws Exception {
    String id = createPoll();
    UUID interactionId = UUID.fromString(id);
    List<Vote> logged = new CopyOnWriteArrayList<>();
    try (VoteLog.Subscription _ =
        log.subscribe(vote -> {
          if (vote.interactionId().equals(interactionId)) {
            logged.add(vote);
          }
        })) {
      open(id);
      awaitAccepted(id, UUID.randomUUID(), "1");

      Map<UUID, Long> sentAfterClose = new ConcurrentHashMap<>();
      Set<UUID> acceptedAfterClose = ConcurrentHashMap.newKeySet();
      AtomicBoolean closeReturned = new AtomicBoolean();
      AtomicBoolean stop = new AtomicBoolean();
      Map<String, Object> closed;
      try (ExecutorService voters = Executors.newFixedThreadPool(VOTER_THREADS)) {
        for (int t = 0; t < VOTER_THREADS; t++) {
          List<UUID> participants =
              IntStream.range(0, PARTICIPANTS_PER_THREAD).mapToObj(_ -> UUID.randomUUID()).toList();
          voters.submit(() -> {
            while (!stop.get()) {
              for (UUID participant : participants) {
                UUID voteId = UUID.randomUUID();
                boolean afterClose = closeReturned.get();
                HttpStatus status = cast(id, voteId, participant, randomChoice());
                if (afterClose) {
                  sentAfterClose.put(voteId, 0L);
                  if (status == HttpStatus.ACCEPTED) {
                    acceptedAfterClose.add(voteId);
                  }
                }
              }
            }
          });
        }
        await().atMost(Duration.ofSeconds(30)).until(() -> logged.size() >= 2 * PARTICIPANTS);
        closed = http.post().uri("/api/v1/interactions/{id}/close", id).retrieve().body(JSON);
        closeReturned.set(true);
        Thread.sleep(300);
        stop.set(true);
      }
      Instant closedAt = Instant.parse((String) closed.get("closedAt"));

      await()
          .atMost(Duration.ofSeconds(10))
          .until(() -> getResult(id).getStatusCode() == HttpStatus.OK);
      Map<String, Object> result = getResult(id).getBody();

      Map<String, Integer> recount = recount(logged, closedAt);
      assertThat(result.get("counts")).isEqualTo(recount);
      assertThat(result.get("winners")).isEqualTo(winners(recount));
      assertThat(logged.stream().filter(vote -> !vote.receivedAt().isAfter(closedAt)))
          .as("votes counted")
          .hasSizeGreaterThanOrEqualTo(2 * PARTICIPANTS);
      assertThat(sentAfterClose).as("votes sent after the close").isNotEmpty();
      assertThat(logged)
          .filteredOn(vote -> acceptedAfterClose.contains(vote.voteId()))
          .allSatisfy(vote -> assertThat(vote.receivedAt()).isAfter(closedAt));
      await()
          .untilAsserted(
              () -> assertThat(getTally(id)).containsEntry("counts", result.get("counts")));
    }
  }

  @Test
  void readsTheSameResultOnBothApis() {
    String id = createPoll();
    open(id);
    awaitAccepted(id, UUID.randomUUID(), "2");
    awaitAccepted(id, UUID.randomUUID(), "2");
    awaitAccepted(id, UUID.randomUUID(), "3");
    http.post().uri("/api/v1/interactions/{id}/close", id).retrieve().toBodilessEntity();

    await().until(() -> getResult(id).getStatusCode() == HttpStatus.OK);
    Map<String, Object> rest = getResult(id).getBody();

    assertThat(rest)
        .containsEntry("interactionId", id)
        .containsEntry("counts", Map.of("1", 0, "2", 2, "3", 1))
        .containsEntry("winners", List.of("2"))
        .containsKey("finalizedAt");
    assertThat(graphQlResult(id)).isEqualTo(Map.of("data", Map.of("result", rest)));
  }

  @Test
  void hasNoResultUntilTheInteractionCloses() {
    String id = createPoll();
    open(id);

    ResponseEntity<Map<String, Object>> rest = getResult(id);

    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(rest.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(rest.getBody()).containsEntry("title", "Result not found");
    assertThat(getResult(UUID.randomUUID().toString()).getStatusCode())
        .isEqualTo(HttpStatus.NOT_FOUND);
    assertThat(graphQlResult(id))
        .isEqualTo(Map.of("data", Collections.singletonMap("result", null)));
  }

  /** Each participant's last logged vote received by the close, counted per choice. */
  private static Map<String, Integer> recount(List<Vote> logged, Instant closedAt) {
    Map<UUID, String> last = new HashMap<>();
    logged.stream()
        .filter(vote -> !vote.receivedAt().isAfter(closedAt))
        .forEach(vote -> last.put(vote.participantId(), vote.choice()));
    Map<String, Integer> counts = new LinkedHashMap<>(Map.of("1", 0, "2", 0, "3", 0));
    last.values().forEach(choice -> counts.merge(choice, 1, Integer::sum));
    return counts;
  }

  private static List<String> winners(Map<String, Integer> counts) {
    int most = Collections.max(counts.values());
    return most == 0
        ? List.of()
        : counts.entrySet().stream()
            .filter(entry -> entry.getValue() == most)
            .map(Map.Entry::getKey)
            .sorted()
            .toList();
  }

  private static String randomChoice() {
    return String.valueOf(ThreadLocalRandom.current().nextInt(1, 4));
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

  private HttpStatus cast(String id, UUID voteId, UUID participant, String choice) {
    return HttpStatus.valueOf(
        http.post()
            .uri("/api/v1/interactions/{id}/votes", id)
            .contentType(APPLICATION_JSON)
            .body(Map.of("voteId", voteId, "participantId", participant, "choice", choice))
            .retrieve()
            .toBodilessEntity()
            .getStatusCode()
            .value());
  }

  /** Voting learns of the open asynchronously, so the first vote may need a retry. */
  private void awaitAccepted(String id, UUID participant, String choice) {
    UUID voteId = UUID.randomUUID();
    await().until(() -> cast(id, voteId, participant, choice) == HttpStatus.ACCEPTED);
  }

  private ResponseEntity<Map<String, Object>> getResult(String id) {
    return http.get().uri("/api/v1/interactions/{id}/result", id).retrieve().toEntity(JSON);
  }

  private Map<String, Object> getTally(String id) {
    return http.get().uri("/api/v1/interactions/{id}/tally", id).retrieve().body(JSON);
  }

  private Map<String, Object> graphQlResult(String id) {
    return http.post()
        .uri("/graphql")
        .contentType(APPLICATION_JSON)
        .body(
            Map.of(
                "query",
                "query($id: ID!) { result(interactionId: $id) {"
                    + " interactionId counts winners finalizedAt } }",
                "variables",
                Map.of("id", id)))
        .retrieve()
        .body(JSON);
  }
}
