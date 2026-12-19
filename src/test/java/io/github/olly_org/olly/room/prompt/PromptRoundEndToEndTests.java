package io.github.olly_org.olly.room.prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PromptRoundEndToEndTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_LIST =
      new ParameterizedTypeReference<>() {};
  private static final Duration WAIT = Duration.ofSeconds(10);

  @Value("${local.server.port}")
  int port;

  private final HttpClient client = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();
  private RestClient http;

  @BeforeEach
  void setUp() {
    http = RestClient.builder().baseUrl("http://localhost:" + port).build();
  }

  @AfterEach
  void tearDown() {
    client.close();
  }

  @Test
  @SuppressWarnings("unchecked")
  void playsAFullPromptRoundOverWebSocketAndUpdatesSessionLeaderboard() throws Exception {
    Map<String, Object> session =
        http.post()
            .uri("/api/v1/sessions")
            .contentType(APPLICATION_JSON)
            .body(Map.of("kind", "prompt"))
            .retrieve()
            .body(JSON);
    String sessionId = (String) session.get("id");
    String joinCode = (String) session.get("joinCode");

    Map<String, Object> opened =
        http.post().uri("/api/v1/sessions/{id}/room", sessionId).retrieve().body(JSON);
    String roomId = (String) opened.get("roomId");
    String hostToken = (String) opened.get("hostToken");

    Map<String, Object> alice = join(joinCode, "Alice");
    Map<String, Object> bob = join(joinCode, "Bob");
    Map<String, Object> carol = join(joinCode, "Carol");

    try (Ws host = connect(roomId, hostToken);
        Ws aliceWs = connect(roomId, (String) alice.get("resumeToken"));
        Ws bobWs = connect(roomId, (String) bob.get("resumeToken"));
        Ws carolWs = connect(roomId, (String) carol.get("resumeToken"))) {
      host.sendInput("start_round", Map.of("prompt", "Best terrible invention?"));

      aliceWs.awaitPhase("SUBMITTING");
      bobWs.awaitPhase("SUBMITTING");
      carolWs.awaitPhase("SUBMITTING");

      // Blocked submission is rejected cleanly over WebSocket.
      String badInput = aliceWs.sendInput("submit", Map.of("text", "total shit"));
      Map<String, Object> err = aliceWs.awaitError(badInput);
      assertThat(err).containsEntry("code", "BAD_REQUEST");

      aliceWs.sendInput("submit", Map.of("text", "Inflatable dartboard"));
      bobWs.sendInput("submit", Map.of("text", "Solar-powered flashlight"));
      carolWs.sendInput("submit", Map.of("text", "Waterproof tea bag"));

      Map<String, Object> aliceVoting = aliceWs.awaitPhase("VOTING");
      bobWs.awaitPhase("VOTING");
      carolWs.awaitPhase("VOTING");

      List<Map<String, Object>> subs = (List<Map<String, Object>>) aliceVoting.get("submissions");
      String aliceSubId = findId(subs, "Inflatable dartboard");
      String bobSubId = findId(subs, "Solar-powered flashlight");
      String carolSubId = findId(subs, "Waterproof tea bag");

      // Self-vote is rejected over WebSocket.
      String selfVote = aliceWs.sendInput("vote", Map.of("submissionId", aliceSubId));
      assertThat(aliceWs.awaitError(selfVote).get("message").toString()).contains("own submission");

      aliceWs.sendInput("vote", Map.of("submissionId", bobSubId));
      bobWs.sendInput("vote", Map.of("submissionId", carolSubId));
      carolWs.sendInput("vote", Map.of("submissionId", bobSubId));

      Map<String, Object> hostReveal = host.awaitPhase("REVEAL");
      aliceWs.awaitPhase("REVEAL");
      assertThat((List<String>) hostReveal.get("winners")).containsExactly(bobSubId);

      // Author scores persisted to voting.leaderboard!
      List<Map<String, Object>> board =
          http.get().uri("/api/v1/sessions/{id}/leaderboard", sessionId).retrieve().body(JSON_LIST);
      assertThat(board).hasSize(2);
      assertThat(board.get(0))
          .containsEntry("participantId", bob.get("participantId"))
          .containsEntry("score", 400)
          .containsEntry("rank", 1);
      assertThat(board.get(1))
          .containsEntry("participantId", carol.get("participantId"))
          .containsEntry("score", 100)
          .containsEntry("rank", 2);
    }
  }

  private Map<String, Object> join(String joinCode, String name) {
    return http.post()
        .uri("/api/v1/rooms/join")
        .contentType(APPLICATION_JSON)
        .body(Map.of("joinCode", joinCode, "displayName", name))
        .retrieve()
        .body(JSON);
  }

  private static String findId(List<Map<String, Object>> submissions, String text) {
    return submissions.stream()
        .filter(s -> text.equals(s.get("text")))
        .map(s -> (String) s.get("id"))
        .findFirst()
        .orElseThrow();
  }

  private Ws connect(String roomId, String token) throws Exception {
    Ws ws = new Ws();
    ws.socket =
        client
            .newWebSocketBuilder()
            .buildAsync(URI.create("ws://localhost:" + port + "/ws/rooms/" + roomId), ws)
            .get(WAIT.toSeconds(), TimeUnit.SECONDS);
    ws.send(Map.of("type", "hello", "token", token));
    assertThat(ws.next()).containsEntry("type", "welcome");
    assertThat(ws.next()).containsEntry("type", "view");
    return ws;
  }

  private final class Ws implements WebSocket.Listener, AutoCloseable {
    private final BlockingQueue<Map<String, Object>> messages = new LinkedBlockingQueue<>();
    private final StringBuilder partial = new StringBuilder();
    private WebSocket socket;

    void send(Map<String, Object> frame) {
      socket.sendText(json.writeValueAsString(frame), true).join();
    }

    String sendInput(String kind, Map<String, Object> payload) {
      String id = UUID.randomUUID().toString();
      send(Map.of("type", "input", "inputId", id, "kind", kind, "payload", payload));
      return id;
    }

    Map<String, Object> next() throws InterruptedException {
      Map<String, Object> message = messages.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
      assertThat(message).as("message within %s", WAIT).isNotNull();
      return message;
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> awaitPhase(String phase) throws InterruptedException {
      long deadline = System.nanoTime() + WAIT.toNanos();
      while (System.nanoTime() < deadline) {
        Map<String, Object> frame = next();
        if ("view".equals(frame.get("type"))) {
          Map<String, Object> view = (Map<String, Object>) frame.get("view");
          if (phase.equals(view.get("phase"))) {
            return view;
          }
        }
      }
      throw new AssertionError("Did not observe phase " + phase);
    }

    Map<String, Object> awaitError(String inputId) throws InterruptedException {
      long deadline = System.nanoTime() + WAIT.toNanos();
      while (System.nanoTime() < deadline) {
        Map<String, Object> frame = next();
        if ("error".equals(frame.get("type")) && inputId.equals(frame.get("inputId"))) {
          return frame;
        }
      }
      throw new AssertionError("Did not receive error for inputId " + inputId);
    }

    @Override
    @SuppressWarnings("unchecked")
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
      partial.append(data);
      if (last) {
        messages.add(json.readValue(partial.toString(), Map.class));
        partial.setLength(0);
      }
      webSocket.request(1);
      return null;
    }

    @Override
    public void close() {
      socket.sendClose(WebSocket.NORMAL_CLOSURE, "").join();
    }
  }
}
