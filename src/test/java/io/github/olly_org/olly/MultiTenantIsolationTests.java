package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import com.sun.net.httpserver.HttpServer;
import io.github.olly_org.olly.identity.ApiKeyService;
import io.github.olly_org.olly.identity.CreatedApiKey;
import io.github.olly_org.olly.identity.Tenant;
import io.github.olly_org.olly.identity.TenantService;
import io.github.olly_org.olly.integration.CloudEventTypes;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "olly.auth.anonymous.enabled=false",
      "olly.auth.external-jwt.enabled=true",
      "olly.auth.external-jwt.issuer=https://idp.isolation.test",
      "olly.auth.external-jwt.hmac-secret=isolation-external-jwt-secret-0123456789abcdef",
      "olly.integration.allow-private-webhook-urls=true",
      "olly.voting.close-grace=40ms"
    })
class MultiTenantIsolationTests {
  private static final String EXTERNAL_ISSUER = "https://idp.isolation.test";
  private static final byte[] EXTERNAL_SECRET =
      "isolation-external-jwt-secret-0123456789abcdef".getBytes(StandardCharsets.UTF_8);
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_LIST =
      new ParameterizedTypeReference<>() {};

  @Value("${local.server.port}")
  int port;

  @Autowired TenantService tenants;
  @Autowired ApiKeyService apiKeys;
  @Autowired MeterRegistry meters;
  @Autowired JsonMapper json;

  private RestClient http;
  private HttpServer receiver;
  private String receiverBaseUrl;

  @BeforeEach
  void setUp() throws IOException {
    http =
        RestClient.builder()
            .baseUrl("http://localhost:" + port)
            .defaultStatusHandler(status -> true, (request, response) -> {})
            .build();
    receiver = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    receiver.start();
    receiverBaseUrl = "http://127.0.0.1:" + receiver.getAddress().getPort();
  }

  @AfterEach
  void tearDown() {
    if (receiver != null) {
      receiver.stop(0);
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void isolatesAllModulesAcrossTenantsAndRecordsAuthAndWebhookMetrics() {
    List<String> receivedByA = new CopyOnWriteArrayList<>();
    List<String> receivedByB = new CopyOnWriteArrayList<>();
    receiver.createContext(
        "/tenant-a",
        exchange -> {
          receivedByA.add(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    receiver.createContext(
        "/tenant-b",
        exchange -> {
          receivedByB.add(
              new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });

    Tenant tenantA = tenants.create("iso-a-" + shortId(), "Isolation A");
    Tenant tenantB = tenants.create("iso-b-" + shortId(), "Isolation B");
    CreatedApiKey keyA = apiKeys.createForTenant(tenantA.getId(), "Tenant A key");
    CreatedApiKey keyB = apiKeys.createForTenant(tenantB.getId(), "Tenant B key");
    String externalJwtB = signExternalJwt(tenantB.getSlug(), "ext-user-b");

    // 1. Trigger rejected auth metrics (missing credential + bad API key).
    assertThat(
            http.get().uri("/api/v1/session-kinds").retrieve().toBodilessEntity().getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(
            http.get()
                .uri("/api/v1/session-kinds")
                .header(HttpHeaders.AUTHORIZATION, "Bearer olly_live_deadbeef_invalid")
                .retrieve()
                .toBodilessEntity()
                .getStatusCode())
        .isEqualTo(HttpStatus.UNAUTHORIZED);

    // 2. Register tenant-scoped webhooks on both tenants.
    String webhookA =
        (String)
            postJson(
                    "/api/v1/webhooks",
                    keyA.secretKey(),
                    null,
                    Map.of(
                        "url",
                        receiverBaseUrl + "/tenant-a",
                        "description",
                        "A sink",
                        "eventTypes",
                        List.of(CloudEventTypes.WILDCARD)))
                .getBody()
                .get("id");
    postJson(
        "/api/v1/webhooks",
        keyB.secretKey(),
        null,
        Map.of(
            "url",
            receiverBaseUrl + "/tenant-b",
            "description",
            "B sink",
            "eventTypes",
            List.of(CloudEventTypes.WILDCARD)));

    // 3. Tenant A creates an API key, a quiz session, opens a quiz, mints a participant JWT and
    // votes.
    String extraKeyA =
        (String)
            postJson("/api/v1/api-keys", keyA.secretKey(), null, Map.of("name", "Extra A"))
                .getBody()
                .get("id");
    Map<String, Object> quizSessionA =
        postJson("/api/v1/sessions", keyA.secretKey(), null, Map.of("kind", "quiz")).getBody();
    String quizSessionIdA = (String) quizSessionA.get("id");
    String quizJoinCodeA = (String) quizSessionA.get("joinCode");

    String quizInteractionA =
        (String)
            postJson(
                    "/api/v1/sessions/" + quizSessionIdA + "/interactions",
                    keyA.secretKey(),
                    null,
                    Map.of(
                        "kind",
                        "quiz",
                        "definition",
                        Map.of(
                            "question",
                            "2 + 2?",
                            "options",
                            List.of("3", "4"),
                            "correctOption",
                            "2")))
                .getBody()
                .get("id");
    http.post()
        .uri("/api/v1/interactions/{id}/open", quizInteractionA)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
        .retrieve()
        .toBodilessEntity();

    UUID participantA = UUID.randomUUID();
    String participantTokenA =
        (String)
            postJson(
                    "/api/v1/auth/participant-token",
                    keyA.secretKey(),
                    null,
                    Map.of("participantId", participantA))
                .getBody()
                .get("token");

    // Tenant B cannot vote in Tenant A's open interaction even with spoofed X-Tenant-Id.
    assertThat(
            postJson(
                    "/api/v1/interactions/" + quizInteractionA + "/votes",
                    keyB.secretKey(),
                    tenantA.getId(),
                    Map.of(
                        "voteId", UUID.randomUUID(),
                        "participantId", UUID.randomUUID(),
                        "choice", "2"))
                .getStatusCode())
        .isEqualTo(HttpStatus.CONFLICT);

    // Tenant A's participant casts a valid vote, then Tenant A closes the quiz.
    String voteId = UUID.randomUUID().toString();
    await()
        .untilAsserted(() ->
            assertThat(
                    postJson(
                            "/api/v1/interactions/" + quizInteractionA + "/votes",
                            participantTokenA,
                            null,
                            Map.of(
                                "voteId", voteId,
                                "participantId", participantA,
                                "choice", "2"))
                        .getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED));

    http.post()
        .uri("/api/v1/interactions/{id}/close", quizInteractionA)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
        .retrieve()
        .toBodilessEntity();

    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() ->
            assertThat(
                    get(
                            "/api/v1/interactions/" + quizInteractionA + "/result",
                            keyA.secretKey(),
                            null)
                        .getStatusCode())
                .isEqualTo(HttpStatus.OK));

    // 4. Tenant A opens a prompt room.
    Map<String, Object> roomSessionA =
        postJson("/api/v1/sessions", keyA.secretKey(), null, Map.of("kind", "prompt")).getBody();
    String roomJoinCodeA = (String) roomSessionA.get("joinCode");
    Map<String, Object> openedRoomA =
        http.post()
            .uri("/api/v1/sessions/{id}/room", roomSessionA.get("id"))
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
            .retrieve()
            .body(JSON);
    String roomIdA = (String) openedRoomA.get("roomId");
    String roomHostTokenA = (String) openedRoomA.get("hostToken");

    // 5. Verify Tenant B (both API key and External JWT, with forged X-Tenant-Id) is blocked from
    //    every Tenant A resource across identity, session, voting, room, and integration.
    for (String credB : List.of(keyB.secretKey(), externalJwtB)) {
      assertThat(get("/api/v1/api-keys/" + extraKeyA, credB, tenantA.getId()).getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(get("/api/v1/sessions/" + quizSessionIdA, credB, tenantA.getId()).getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(
              get("/api/v1/interactions/" + quizInteractionA, credB, tenantA.getId())
                  .getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(
              get("/api/v1/interactions/" + quizInteractionA + "/result", credB, tenantA.getId())
                  .getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(
              get("/api/v1/sessions/" + quizSessionIdA + "/leaderboard", credB, tenantA.getId())
                  .getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(get("/api/v1/rooms/" + roomIdA, credB, tenantA.getId()).getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(
              postJson(
                      "/api/v1/rooms/join",
                      credB,
                      tenantA.getId(),
                      Map.of("joinCode", roomJoinCodeA, "displayName", "Intruder"))
                  .getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(
              http.post()
                  .uri("/api/v1/rooms/{id}/inputs", roomIdA)
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + credB)
                  .header("X-Tenant-Id", tenantA.getId().toString())
                  .header("X-Room-Token", roomHostTokenA)
                  .contentType(APPLICATION_JSON)
                  .body(
                      Map.of(
                          "inputId",
                          UUID.randomUUID(),
                          "kind",
                          "start_round",
                          "payload",
                          Map.of("prompt", "Hijack")))
                  .retrieve()
                  .toEntity(JSON)
                  .getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(get("/api/v1/webhooks/" + webhookA, credB, tenantA.getId()).getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(
              get("/api/v1/webhooks/" + webhookA + "/deliveries", credB, tenantA.getId())
                  .getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);

      // GraphQL isolation check (including join-code lookup and webhook lookup).
      Map<String, Object> gql =
          postJson(
                  "/graphql",
                  credB,
                  tenantA.getId(),
                  Map.of(
                      "query",
                      "query($sid: ID!, $code: String!, $wid: ID!) {"
                          + " session(id: $sid) { id }"
                          + " sessionByJoinCode(code: $code) { id }"
                          + " webhook(id: $wid) { id } }",
                      "variables",
                      Map.of("sid", quizSessionIdA, "code", quizJoinCodeA, "wid", webhookA)))
              .getBody();
      assertThat(gql).doesNotContainKey("errors");
      Map<String, Object> data = (Map<String, Object>) gql.get("data");
      assertThat(data.get("session")).isNull();
      assertThat(data.get("sessionByJoinCode")).isNull();
      assertThat(data.get("webhook")).isNull();
    }

    // 6. Verify webhooks delivered ONLY to Tenant A and NEVER leaked to Tenant B.
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(receivedByA).hasSizeGreaterThanOrEqualTo(4));
    assertThat(receivedByB).isEmpty();

    // 7. Verify Micrometer auth & webhook metrics and operator protection on /actuator/metrics.
    assertThat(
            meters
                .get("olly.auth.requests")
                .tag("method", "api-key")
                .tag("outcome", "authenticated")
                .counter()
                .count())
        .isGreaterThan(0);
    assertThat(
            meters
                .get("olly.auth.requests")
                .tag("method", "external-jwt")
                .tag("outcome", "authenticated")
                .counter()
                .count())
        .isGreaterThan(0);
    assertThat(
            meters
                .get("olly.auth.requests")
                .tag("method", "participant-jwt")
                .tag("outcome", "authenticated")
                .counter()
                .count())
        .isGreaterThan(0);
    assertThat(
            meters
                .get("olly.auth.requests")
                .tag("method", "none")
                .tag("outcome", "rejected")
                .counter()
                .count())
        .isGreaterThan(0);
    assertThat(
            meters
                .get("olly.auth.requests")
                .tag("method", "api-key")
                .tag("outcome", "rejected")
                .counter()
                .count())
        .isGreaterThan(0);
    assertThat(meters.get("olly.webhooks.deliveries").tag("outcome", "delivered").counter().count())
        .isGreaterThanOrEqualTo(4);
    assertThat(meters.get("olly.webhooks.delivery.duration").timer().count())
        .isGreaterThanOrEqualTo(4);

    assertThat(get("/actuator/metrics/olly.auth.requests", keyA.secretKey(), null).getStatusCode())
        .isEqualTo(HttpStatus.OK);
    assertThat(get("/actuator/metrics/olly.auth.requests", participantTokenA, null).getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);

    // Tenant A's own deliveries remain visible to Tenant A.
    List<Map<String, Object>> deliveriesA =
        http.get()
            .uri("/api/v1/webhooks/{id}/deliveries", webhookA)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
            .retrieve()
            .body(JSON_LIST);
    assertThat(deliveriesA).isNotEmpty();
  }

  private ResponseEntity<Map<String, Object>> get(String uri, String bearer, UUID spoofedTenant) {
    RestClient.RequestHeadersSpec<?> req =
        http.get().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer);
    if (spoofedTenant != null) {
      req = req.header("X-Tenant-Id", spoofedTenant.toString());
    }
    return req.retrieve().toEntity(JSON);
  }

  private ResponseEntity<Map<String, Object>> postJson(
      String uri, String bearer, UUID spoofedTenant, Object body) {
    RestClient.RequestBodySpec req =
        http.post()
            .uri(uri)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearer)
            .contentType(APPLICATION_JSON);
    if (spoofedTenant != null) {
      req = req.header("X-Tenant-Id", spoofedTenant.toString());
    }
    return req.body(body).retrieve().toEntity(JSON);
  }

  private String signExternalJwt(String tenantSlug, String subject) {
    Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
    String header =
        encoder.encodeToString(json.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
    String payload =
        encoder.encodeToString(
            json.writeValueAsBytes(
                Map.of(
                    "iss", EXTERNAL_ISSUER,
                    "sub", subject,
                    "tenant_id", tenantSlug,
                    "exp", Instant.now().plusSeconds(300).getEpochSecond())));
    String input = header + "." + payload;
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(EXTERNAL_SECRET, "HmacSHA256"));
      return input
          + "."
          + encoder.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  private static String shortId() {
    return UUID.randomUUID().toString().substring(0, 8);
  }
}
