package io.github.olly_org.olly.room.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import io.github.olly_org.olly.room.RoomGame;
import io.github.olly_org.olly.room.TestCounterRoomGame;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.session.SessionType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(RoomWebSocketTests.TestGameConfiguration.class)
class RoomWebSocketTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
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
  void streamsPersonalizedViewsHandlesInputsAndSupportsResumeOverRawWebSocket() throws Exception {
    Map<String, Object> session = createSession();
    String sessionId = (String) session.get("id");
    String joinCode = (String) session.get("joinCode");
    Map<String, Object> opened = openRoom(sessionId);
    String roomId = (String) opened.get("roomId");
    String hostToken = (String) opened.get("hostToken");

    Map<String, Object> alice = joinRoom(joinCode, "Alice");
    Map<String, Object> bob = joinRoom(joinCode, "Bob");
    String aliceToken = (String) alice.get("resumeToken");
    String bobToken = (String) bob.get("resumeToken");

    try (RoomWs hostWs = connect(roomId);
        RoomWs aliceWs = connect(roomId);
        RoomWs bobWs = connect(roomId)) {
      hostWs.send(Map.of("type", "hello", "token", hostToken));
      aliceWs.send(Map.of("type", "hello", "token", aliceToken));
      bobWs.send(Map.of("type", "hello", "token", bobToken));

      assertThat(hostWs.next()).containsEntry("type", "welcome").containsEntry("role", "HOST");
      assertThat(aliceWs.next())
          .containsEntry("type", "welcome")
          .containsEntry("role", "PLAYER")
          .containsEntry("participantId", alice.get("participantId"));
      assertThat(bobWs.next())
          .containsEntry("type", "welcome")
          .containsEntry("role", "PLAYER")
          .containsEntry("participantId", bob.get("participantId"));

      Map<String, Object> hostInitial = hostWs.next();
      Map<String, Object> aliceInitial = aliceWs.next();
      Map<String, Object> bobInitial = bobWs.next();
      assertThat((Map<String, Object>) hostInitial.get("view")).doesNotContainKey("yourSecret");
      assertThat((Map<String, Object>) aliceInitial.get("view"))
          .containsEntry("yourSecret", "secret-Alice");
      assertThat((Map<String, Object>) bobInitial.get("view"))
          .containsEntry("yourSecret", "secret-Bob");

      // Player sending a host-only input gets BAD_REQUEST error and stays connected.
      String badInputId = UUID.randomUUID().toString();
      aliceWs.send(
          Map.of(
              "type",
              "input",
              "inputId",
              badInputId,
              "kind",
              "start_timer",
              "payload",
              Map.of("durationMillis", 100)));
      assertThat(aliceWs.next())
          .containsEntry("type", "error")
          .containsEntry("inputId", badInputId)
          .containsEntry("code", "BAD_REQUEST");
      aliceWs.send(Map.of("type", "ping"));
      assertThat(aliceWs.next()).containsEntry("type", "pong");

      // Host starts a short timer: every connected viewer receives the TIMED and then EXPIRED
      // views.
      String timerInputId = UUID.randomUUID().toString();
      hostWs.send(
          Map.of(
              "type",
              "input",
              "inputId",
              timerInputId,
              "kind",
              "start_timer",
              "payload",
              Map.of("durationMillis", 150)));
      assertThat(hostWs.nextOfType("ack")).containsEntry("inputId", timerInputId);

      Map<String, Object> aliceExpired = aliceWs.nextViewWithPhase("EXPIRED");
      Map<String, Object> bobExpired = bobWs.nextViewWithPhase("EXPIRED");
      Map<String, Object> hostExpired = hostWs.nextViewWithPhase("EXPIRED");
      assertThat((Map<String, Object>) aliceExpired.get("view"))
          .containsEntry("yourSecret", "secret-Alice");
      assertThat((Map<String, Object>) bobExpired.get("view"))
          .containsEntry("yourSecret", "secret-Bob");
      assertThat((Map<String, Object>) hostExpired.get("view")).doesNotContainKey("yourSecret");
    }

    // Reconnecting on a fresh socket with the same resumeToken restores Alice's latest view.
    try (RoomWs resumedWs = connect(roomId)) {
      resumedWs.send(Map.of("type", "hello", "token", aliceToken));
      assertThat(resumedWs.next())
          .containsEntry("type", "welcome")
          .containsEntry("participantId", alice.get("participantId"));
      Map<String, Object> resumedView = resumedWs.next();
      assertThat((Map<String, Object>) resumedView.get("view"))
          .containsEntry("phase", "EXPIRED")
          .containsEntry("yourSecret", "secret-Alice");
    }
  }

  @Test
  void rejectsTokensInQueryStringMissingHelloBadTokenAndUnknownRoom() throws Exception {
    Map<String, Object> opened = openRoom((String) createSession().get("id"));
    String roomId = (String) opened.get("roomId");

    try (RoomWs queryToken = connectRaw("/ws/rooms/" + roomId + "?token=secret")) {
      assertThat(queryToken.awaitCloseCode()).isEqualTo(1008);
    }

    try (RoomWs noHello = connect(roomId)) {
      noHello.send(Map.of("type", "ping"));
      assertThat(noHello.next())
          .containsEntry("type", "error")
          .containsEntry("code", "UNAUTHORIZED");
      assertThat(noHello.awaitCloseCode()).isEqualTo(4401);
    }

    try (RoomWs badToken = connect(roomId)) {
      badToken.send(Map.of("type", "hello", "token", "wrong-token"));
      assertThat(badToken.next())
          .containsEntry("type", "error")
          .containsEntry("code", "UNAUTHORIZED");
      assertThat(badToken.awaitCloseCode()).isEqualTo(4401);
    }

    try (RoomWs unknownRoom = connect(UUID.randomUUID().toString())) {
      unknownRoom.send(Map.of("type", "hello", "token", "any-token"));
      assertThat(unknownRoom.next())
          .containsEntry("type", "error")
          .containsEntry("code", "NOT_FOUND");
      assertThat(unknownRoom.awaitCloseCode()).isEqualTo(4404);
    }
  }

  private Map<String, Object> createSession() {
    return http.post()
        .uri("/api/v1/sessions")
        .contentType(APPLICATION_JSON)
        .body(Map.of("kind", "acme.counter"))
        .retrieve()
        .body(JSON);
  }

  private Map<String, Object> openRoom(String sessionId) {
    return http.post().uri("/api/v1/sessions/{id}/room", sessionId).retrieve().body(JSON);
  }

  private Map<String, Object> joinRoom(String joinCode, String displayName) {
    return http.post()
        .uri("/api/v1/rooms/join")
        .contentType(APPLICATION_JSON)
        .body(Map.of("joinCode", joinCode, "displayName", displayName))
        .retrieve()
        .body(JSON);
  }

  private RoomWs connect(String roomId) throws Exception {
    return connectRaw("/ws/rooms/" + roomId);
  }

  private RoomWs connectRaw(String path) throws Exception {
    RoomWs ws = new RoomWs();
    ws.socket =
        client
            .newWebSocketBuilder()
            .buildAsync(URI.create("ws://localhost:" + port + path), ws)
            .get(WAIT.toSeconds(), TimeUnit.SECONDS);
    return ws;
  }

  private final class RoomWs implements WebSocket.Listener, AutoCloseable {
    private final BlockingQueue<Map<String, Object>> messages = new LinkedBlockingQueue<>();
    private final CompletableFuture<Integer> closeCode = new CompletableFuture<>();
    private final StringBuilder partial = new StringBuilder();
    private WebSocket socket;

    void send(Map<String, Object> frame) {
      socket.sendText(json.writeValueAsString(frame), true).join();
    }

    Map<String, Object> next() throws InterruptedException {
      Map<String, Object> message = messages.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
      assertThat(message).as("message within %s", WAIT).isNotNull();
      return message;
    }

    Map<String, Object> nextOfType(String type) throws InterruptedException {
      long deadline = System.nanoTime() + WAIT.toNanos();
      while (System.nanoTime() < deadline) {
        Map<String, Object> message = next();
        if (type.equals(message.get("type"))) {
          return message;
        }
      }
      throw new AssertionError("No frame of type " + type);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> nextViewWithPhase(String phase) throws InterruptedException {
      long deadline = System.nanoTime() + WAIT.toNanos();
      while (System.nanoTime() < deadline) {
        Map<String, Object> message = next();
        if ("view".equals(message.get("type"))) {
          Map<String, Object> view = (Map<String, Object>) message.get("view");
          if (phase.equals(view.get("phase"))) {
            return message;
          }
        }
      }
      throw new AssertionError("No view with phase " + phase);
    }

    int awaitCloseCode() throws Exception {
      return closeCode.get(WAIT.toSeconds(), TimeUnit.SECONDS);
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
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
      closeCode.complete(statusCode);
      return WebSocket.Listener.super.onClose(webSocket, statusCode, reason);
    }

    @Override
    public void close() {
      if (!closeCode.isDone()) {
        try {
          socket.sendClose(WebSocket.NORMAL_CLOSURE, "").join();
        } catch (RuntimeException ignored) {
          // Already closed by server.
        }
      }
    }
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
