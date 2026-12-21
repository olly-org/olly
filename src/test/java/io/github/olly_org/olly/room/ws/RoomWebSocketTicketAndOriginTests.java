package io.github.olly_org.olly.room.ws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import io.github.olly_org.olly.identity.ApiKeyService;
import io.github.olly_org.olly.identity.CreatedApiKey;
import io.github.olly_org.olly.identity.Tenant;
import io.github.olly_org.olly.identity.TenantService;
import io.github.olly_org.olly.room.RoomGame;
import io.github.olly_org.olly.room.TestCounterRoomGame;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.session.SessionType;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "olly.auth.anonymous.enabled=false",
      "olly.auth.allowed-origins=https://embed.example.test",
      "olly.auth.ws-ticket.ttl=5s"
    })
@Import(RoomWebSocketTicketAndOriginTests.TestGameConfiguration.class)
class RoomWebSocketTicketAndOriginTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final Duration WAIT = Duration.ofSeconds(10);

  @Value("${local.server.port}")
  int port;

  @Autowired TenantService tenants;
  @Autowired ApiKeyService apiKeys;

  private final HttpClient client = HttpClient.newHttpClient();
  private final JsonMapper json = JsonMapper.builder().build();
  private RestClient http;

  @BeforeEach
  void setUp() {
    http =
        RestClient.builder()
            .baseUrl("http://localhost:" + port)
            .defaultStatusHandler(status -> true, (request, response) -> {})
            .build();
  }

  @AfterEach
  void tearDown() {
    client.close();
  }

  @Test
  @SuppressWarnings("unchecked")
  void authenticatesMultiTenantRoomWithSingleUseTicketAndRejectsReplayOrPlainHello()
      throws Exception {
    Tenant tenantA = tenants.create("ws-a-" + shortId(), "WS Tenant A");
    Tenant tenantB = tenants.create("ws-b-" + shortId(), "WS Tenant B");
    CreatedApiKey keyA = apiKeys.createForTenant(tenantA.getId(), "WS Key A");
    CreatedApiKey keyB = apiKeys.createForTenant(tenantB.getId(), "WS Key B");

    String sessionId =
        (String)
            http.post()
                .uri("/api/v1/sessions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
                .contentType(APPLICATION_JSON)
                .body(Map.of("kind", "acme.ticket-counter"))
                .retrieve()
                .body(JSON)
                .get("id");
    Map<String, Object> opened =
        http.post()
            .uri("/api/v1/sessions/{id}/room", sessionId)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
            .retrieve()
            .body(JSON);
    String roomId = (String) opened.get("roomId");
    String hostToken = (String) opened.get("hostToken");

    // Plain hello without ticket is rejected when anonymous access is disabled.
    try (RoomWs noTicket = connect(roomId, null)) {
      noTicket.send(Map.of("type", "hello", "token", hostToken));
      assertThat(noTicket.next())
          .containsEntry("type", "error")
          .containsEntry("code", "UNAUTHORIZED");
      assertThat(noTicket.awaitCloseCode()).isEqualTo(4401);
    }

    // Ticket passed in the query string is rejected immediately.
    try (RoomWs queryTicket = connectRaw("/ws/rooms/" + roomId + "?ticket=wst_abc", null)) {
      assertThat(queryTicket.awaitCloseCode()).isEqualTo(1008);
    }

    // Tenant A mints a ticket carrying the room token and connects + sends an input.
    String ticketA = mintTicket(keyA.secretKey(), roomId, hostToken);
    try (RoomWs hostWs = connect(roomId, "https://embed.example.test")) {
      hostWs.send(Map.of("type", "hello", "ticket", ticketA));
      assertThat(hostWs.next()).containsEntry("type", "welcome").containsEntry("role", "HOST");
      assertThat(hostWs.next()).containsEntry("type", "view");

      String inputId = UUID.randomUUID().toString();
      hostWs.send(
          Map.of(
              "type",
              "input",
              "inputId",
              inputId,
              "kind",
              "start_timer",
              "payload",
              Map.of("durationMillis", 100)));
      assertThat(hostWs.nextOfType("ack")).containsEntry("inputId", inputId);
    }

    // Replaying the same single-use ticket fails.
    try (RoomWs replay = connect(roomId, null)) {
      replay.send(Map.of("type", "hello", "ticket", ticketA));
      assertThat(replay.next())
          .containsEntry("type", "error")
          .containsEntry("code", "UNAUTHORIZED");
      assertThat(replay.awaitCloseCode()).isEqualTo(4401);
    }

    // A ticket minted without roomToken still works when token is sent alongside ticket in hello.
    String separateTicket = mintTicket(keyA.secretKey(), roomId, null);
    try (RoomWs hostWs2 = connect(roomId, null)) {
      hostWs2.send(Map.of("type", "hello", "ticket", separateTicket, "token", hostToken));
      assertThat(hostWs2.next()).containsEntry("type", "welcome").containsEntry("role", "HOST");
    }

    // Tenant B's ticket cannot access Tenant A's room even with Tenant A's room token.
    String ticketB = mintTicket(keyB.secretKey(), roomId, hostToken);
    try (RoomWs crossTenant = connect(roomId, null)) {
      crossTenant.send(Map.of("type", "hello", "ticket", ticketB));
      assertThat(crossTenant.next())
          .containsEntry("type", "error")
          .containsEntry("code", "NOT_FOUND");
      assertThat(crossTenant.awaitCloseCode()).isEqualTo(4404);
    }
  }

  @Test
  void rejectsDisallowedWebSocketOrigin() {
    String roomId = UUID.randomUUID().toString();
    assertThatThrownBy(() -> connect(roomId, "https://evil.example.test"))
        .isInstanceOf(ExecutionException.class)
        .cause()
        .isInstanceOf(WebSocketHandshakeException.class)
        .satisfies(error ->
            assertThat(((WebSocketHandshakeException) error).getResponse().statusCode())
                .isEqualTo(403));
  }

  private String mintTicket(String apiKey, String roomId, String roomToken) {
    Map<String, Object> body =
        roomToken == null
            ? Map.of("roomId", roomId)
            : Map.of("roomId", roomId, "roomToken", roomToken);
    Map<String, Object> response =
        http.post()
            .uri("/api/v1/auth/ws-ticket")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
            .contentType(APPLICATION_JSON)
            .body(body)
            .retrieve()
            .body(JSON);
    return (String) response.get("ticket");
  }

  private RoomWs connect(String roomId, String origin) throws Exception {
    return connectRaw("/ws/rooms/" + roomId, origin);
  }

  private RoomWs connectRaw(String path, String origin) throws Exception {
    RoomWs ws = new RoomWs();
    WebSocket.Builder builder = client.newWebSocketBuilder();
    if (origin != null) {
      builder.header("Origin", origin);
    }
    ws.socket =
        builder
            .buildAsync(URI.create("ws://localhost:" + port + path), ws)
            .get(WAIT.toSeconds(), TimeUnit.SECONDS);
    return ws;
  }

  private static String shortId() {
    return UUID.randomUUID().toString().substring(0, 8);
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
    static final SessionKind COUNTER = new SessionKind("acme.ticket-counter");

    @Bean
    SessionType testTicketCounterSessionType() {
      return new SessionType() {
        @Override
        public SessionKind kind() {
          return COUNTER;
        }

        @Override
        public String displayName() {
          return "Ticket Counter";
        }
      };
    }

    @Bean
    RoomGame<?> testTicketCounterRoomGame() {
      return new TestCounterRoomGame(COUNTER);
    }
  }
}
