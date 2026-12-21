package io.github.olly_org.olly.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.olly_org.olly.identity.ApiKeyService;
import io.github.olly_org.olly.identity.CreatedApiKey;
import io.github.olly_org.olly.identity.Tenant;
import io.github.olly_org.olly.identity.TenantService;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "olly.integration.allow-private-webhook-urls=true",
      "olly.integration.retry-base-delay=40ms",
      "olly.integration.max-delivery-attempts=3",
      "olly.integration.circuit-failure-threshold=3",
      "olly.integration.circuit-cooldown=30s",
      "olly.voting.close-grace=40ms"
    })
class WebhookDeliveryTests {
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};
  private static final ParameterizedTypeReference<List<Map<String, Object>>> JSON_LIST =
      new ParameterizedTypeReference<>() {};
  private static final String DELIVERY_FIELDS =
      "{ id webhookId eventId eventType state attempts nextAttemptAt lastStatusCode lastError"
          + " deliveredAt createdAt updatedAt }";

  @Value("${local.server.port}")
  int port;

  @Autowired TenantService tenants;
  @Autowired ApiKeyService apiKeys;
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
  void deliversSignedCloudEventsAndMatchesDeliveryInspectionAcrossRestAndGraphQl() {
    List<ReceivedRequest> received = new CopyOnWriteArrayList<>();
    receiver.createContext(
        "/ok",
        exchange -> {
          received.add(capture(exchange));
          respond(exchange, 200);
        });

    String apiKey = newTenantApiKey("ok");
    Map<String, Object> webhook =
        createWebhook(
            apiKey,
            receiverBaseUrl + "/ok",
            List.of(CloudEventTypes.SESSION_CREATED, CloudEventTypes.INTERACTION_RESULT_FINALIZED));
    String webhookId = (String) webhook.get("id");
    String signingSecret = (String) webhook.get("signingSecret");

    String sessionId = createSession(apiKey);
    String interactionId = createAndOpenPoll(apiKey, sessionId);
    castVote(apiKey, interactionId, "1");
    http.post()
        .uri("/api/v1/interactions/{id}/close", interactionId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
        .retrieve()
        .toBodilessEntity();

    await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(received).hasSize(2));

    for (ReceivedRequest req : received) {
      assertThat(req.contentType()).isEqualTo(CloudEvent.MEDIA_TYPE);
      assertThat(req.webhookId()).isEqualTo(webhookId);
      assertThat(
              WebhookSigner.verify(
                  signingSecret, req.signature(), req.body(), Instant.now(), Duration.ofMinutes(5)))
          .isTrue();
      assertThat(req.signature()).startsWith("t=" + req.timestamp() + ",v1=");
    }

    List<String> eventTypes =
        received.stream().map(r -> json.readTree(r.body()).get("type").stringValue()).toList();
    assertThat(eventTypes)
        .containsExactlyInAnyOrder(
            CloudEventTypes.SESSION_CREATED, CloudEventTypes.INTERACTION_RESULT_FINALIZED);

    JsonNode finalizedPayload =
        received.stream()
            .map(r -> json.readTree(r.body()))
            .filter(n ->
                CloudEventTypes.INTERACTION_RESULT_FINALIZED.equals(n.get("type").stringValue()))
            .findFirst()
            .orElseThrow();
    assertThat(finalizedPayload.get("data").get("interactionId").stringValue())
        .isEqualTo(interactionId);
    assertThat(finalizedPayload.get("data").get("winners").get(0).stringValue()).isEqualTo("1");

    // Verify REST and GraphQL delivery inspection parity.
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          List<Map<String, Object>> restDeliveries = listDeliveriesRest(apiKey, webhookId);
          assertThat(restDeliveries).hasSize(2);
          assertThat(restDeliveries)
              .allSatisfy(d -> {
                assertThat(d).containsEntry("state", "DELIVERED");
                assertThat(d).containsEntry("attempts", 1);
                assertThat(d).containsEntry("lastStatusCode", 200);
                assertThat(d.get("deliveredAt")).isNotNull();
              });
          Map<String, Object> gqlResponse =
              http.post()
                  .uri("/graphql")
                  .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                  .contentType(APPLICATION_JSON)
                  .body(
                      Map.of(
                          "query",
                          "query($id: ID!) { webhookDeliveries(webhookId: $id) "
                              + DELIVERY_FIELDS
                              + " }",
                          "variables",
                          Map.of("id", webhookId)))
                  .retrieve()
                  .body(JSON);
          assertThat(gqlResponse).doesNotContainKey("errors");
          List<Map<String, Object>> gqlDeliveries =
              (List<Map<String, Object>>)
                  ((Map<String, Object>) gqlResponse.get("data")).get("webhookDeliveries");
          assertThat(gqlDeliveries).isEqualTo(restDeliveries);
        });
  }

  @Test
  void retriesTransientServerErrorsWithBackoffAndRecovers() {
    AtomicInteger calls = new AtomicInteger();
    receiver.createContext(
        "/flaky",
        exchange -> {
          capture(exchange);
          int attempt = calls.incrementAndGet();
          respond(exchange, attempt < 3 ? 500 : 202);
        });

    String apiKey = newTenantApiKey("flaky");
    Map<String, Object> webhook =
        createWebhook(apiKey, receiverBaseUrl + "/flaky", List.of(CloudEventTypes.SESSION_CREATED));
    String webhookId = (String) webhook.get("id");

    createSession(apiKey);

    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          List<Map<String, Object>> deliveries = listDeliveriesRest(apiKey, webhookId);
          assertThat(deliveries).hasSize(1);
          assertThat(deliveries.getFirst())
              .containsEntry("state", "DELIVERED")
              .containsEntry("attempts", 3)
              .containsEntry("lastStatusCode", 202);
        });

    Map<String, Object> refreshedWebhook = getWebhook(apiKey, webhookId);
    assertThat(refreshedWebhook).containsEntry("consecutiveFailures", 0);
    assertThat(refreshedWebhook.get("circuitOpenUntil")).isNull();
  }

  @Test
  void marksPermanentFailureOpensCircuitBreakerAndDoesNotStallHealthyWebhooks() {
    AtomicInteger failingCalls = new AtomicInteger();
    List<ReceivedRequest> healthyReceived = new CopyOnWriteArrayList<>();

    receiver.createContext(
        "/always-500",
        exchange -> {
          capture(exchange);
          failingCalls.incrementAndGet();
          respond(exchange, 500);
        });
    receiver.createContext(
        "/healthy",
        exchange -> {
          healthyReceived.add(capture(exchange));
          respond(exchange, 200);
        });

    String apiKey = newTenantApiKey("circuit");
    String failingId =
        (String)
            createWebhook(
                    apiKey,
                    receiverBaseUrl + "/always-500",
                    List.of(CloudEventTypes.SESSION_CREATED))
                .get("id");
    createWebhook(apiKey, receiverBaseUrl + "/healthy", List.of(CloudEventTypes.SESSION_CREATED));

    createSession(apiKey);

    // Wait until failing webhook exhausts retries (3 attempts) and opens its circuit breaker.
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          List<Map<String, Object>> deliveries = listDeliveriesRest(apiKey, failingId);
          assertThat(deliveries).hasSize(1);
          assertThat(deliveries.getFirst())
              .containsEntry("state", "FAILED")
              .containsEntry("attempts", 3)
              .containsEntry("lastStatusCode", 500);
          Map<String, Object> state = getWebhook(apiKey, failingId);
          assertThat((Integer) state.get("consecutiveFailures")).isGreaterThanOrEqualTo(3);
          assertThat(state.get("circuitOpenUntil")).isNotNull();
        });
    assertThat(healthyReceived).hasSize(1);
    int callsWhenCircuitOpened = failingCalls.get();

    // A second event still reaches the healthy webhook promptly while the broken one is bypassed.
    createSession(apiKey);
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> assertThat(healthyReceived).hasSize(2));

    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() -> {
          List<Map<String, Object>> deliveries = listDeliveriesRest(apiKey, failingId);
          assertThat(deliveries).hasSize(2);
          assertThat(deliveries.getFirst())
              .containsEntry("state", "PENDING")
              .containsEntry("attempts", 0);
          assertThat((String) deliveries.getFirst().get("lastError")).contains("circuit breaker");
        });
    assertThat(failingCalls.get()).isEqualTo(callsWhenCircuitOpened);
  }

  @Test
  void doesNotFollowHttpRedirects() {
    AtomicInteger targetCalls = new AtomicInteger();
    receiver.createContext(
        "/redirect",
        exchange -> {
          capture(exchange);
          exchange.getResponseHeaders().add("Location", receiverBaseUrl + "/secret-target");
          exchange.sendResponseHeaders(302, -1);
          exchange.close();
        });
    receiver.createContext(
        "/secret-target",
        exchange -> {
          capture(exchange);
          targetCalls.incrementAndGet();
          respond(exchange, 200);
        });

    String apiKey = newTenantApiKey("redirect");
    String webhookId =
        (String)
            createWebhook(
                    apiKey, receiverBaseUrl + "/redirect", List.of(CloudEventTypes.SESSION_CREATED))
                .get("id");

    createSession(apiKey);

    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          List<Map<String, Object>> deliveries = listDeliveriesRest(apiKey, webhookId);
          assertThat(deliveries).hasSize(1);
          assertThat(deliveries.getFirst())
              .containsEntry("state", "FAILED")
              .containsEntry("lastStatusCode", 302);
          assertThat((String) deliveries.getFirst().get("lastError")).contains("Redirect");
        });
    assertThat(targetCalls.get()).isZero();
  }

  private String newTenantApiKey(String label) {
    Tenant tenant =
        tenants.create(
            "del-" + label + "-" + UUID.randomUUID().toString().substring(0, 8),
            "Delivery " + label);
    CreatedApiKey key = apiKeys.createForTenant(tenant.getId(), "Delivery key");
    return key.secretKey();
  }

  private Map<String, Object> createWebhook(String apiKey, String url, List<String> eventTypes) {
    return http.post()
        .uri("/api/v1/webhooks")
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
        .contentType(APPLICATION_JSON)
        .body(Map.of("url", url, "description", "Test hook", "eventTypes", eventTypes))
        .retrieve()
        .body(JSON);
  }

  private Map<String, Object> getWebhook(String apiKey, String webhookId) {
    return http.get()
        .uri("/api/v1/webhooks/{id}", webhookId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
        .retrieve()
        .body(JSON);
  }

  private List<Map<String, Object>> listDeliveriesRest(String apiKey, String webhookId) {
    return http.get()
        .uri("/api/v1/webhooks/{id}/deliveries", webhookId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
        .retrieve()
        .body(JSON_LIST);
  }

  private String createSession(String apiKey) {
    return (String)
        http.post()
            .uri("/api/v1/sessions")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
            .contentType(APPLICATION_JSON)
            .body(Map.of("kind", "poll"))
            .retrieve()
            .body(JSON)
            .get("id");
  }

  private String createAndOpenPoll(String apiKey, String sessionId) {
    String interactionId =
        (String)
            http.post()
                .uri("/api/v1/sessions/{id}/interactions", sessionId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(APPLICATION_JSON)
                .body(
                    Map.of(
                        "kind",
                        "poll",
                        "definition",
                        Map.of(
                            "question", "Tabs or spaces?", "options", List.of("Tabs", "Spaces"))))
                .retrieve()
                .body(JSON)
                .get("id");
    http.post()
        .uri("/api/v1/interactions/{id}/open", interactionId)
        .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
        .retrieve()
        .toBodilessEntity();
    return interactionId;
  }

  private void castVote(String apiKey, String interactionId, String choice) {
    String voteId = UUID.randomUUID().toString();
    UUID participantId = UUID.randomUUID();
    await()
        .untilAsserted(() ->
            assertThat(
                    http.post()
                        .uri("/api/v1/interactions/{id}/votes", interactionId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                        .contentType(APPLICATION_JSON)
                        .body(
                            Map.of(
                                "voteId", voteId,
                                "participantId", participantId,
                                "choice", choice))
                        .retrieve()
                        .toBodilessEntity()
                        .getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED));
  }

  private static ReceivedRequest capture(HttpExchange exchange) throws IOException {
    byte[] body = exchange.getRequestBody().readAllBytes();
    return new ReceivedRequest(
        exchange.getRequestHeaders().getFirst("Content-Type"),
        exchange.getRequestHeaders().getFirst(WebhookSigner.WEBHOOK_ID_HEADER),
        exchange.getRequestHeaders().getFirst(WebhookSigner.TIMESTAMP_HEADER),
        exchange.getRequestHeaders().getFirst(WebhookSigner.SIGNATURE_HEADER),
        body);
  }

  private static void respond(HttpExchange exchange, int status) throws IOException {
    exchange.sendResponseHeaders(status, -1);
    exchange.close();
  }

  private record ReceivedRequest(
      String contentType, String webhookId, String timestamp, String signature, byte[] body) {}
}
