package io.github.olly_org.olly.identity.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import io.github.olly_org.olly.identity.ApiKeyService;
import io.github.olly_org.olly.identity.CreatedApiKey;
import io.github.olly_org.olly.identity.Tenant;
import io.github.olly_org.olly.identity.TenantScope;
import io.github.olly_org.olly.identity.TenantService;
import io.github.olly_org.olly.identity.security.JwtCodec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "olly.auth.anonymous.enabled=false",
      "olly.auth.api-key.enabled=true",
      "olly.auth.participant-jwt.enabled=true",
      "olly.auth.participant-jwt.secret=test-participant-jwt-secret-key-0123456789",
      "olly.auth.external-jwt.enabled=true",
      "olly.auth.external-jwt.issuer=https://idp.example.test",
      "olly.auth.external-jwt.hmac-secret=test-external-jwt-hmac-secret-key-9876543210",
      "olly.auth.allowed-origins=https://embed.example.test"
    })
class SecurityAuthApiTests {
  private static final String EXTERNAL_ISSUER = "https://idp.example.test";
  private static final byte[] EXTERNAL_SECRET =
      "test-external-jwt-hmac-secret-key-9876543210".getBytes(StandardCharsets.UTF_8);
  private static final ParameterizedTypeReference<Map<String, Object>> JSON =
      new ParameterizedTypeReference<>() {};

  @Value("${local.server.port}")
  int port;

  @Autowired TenantService tenants;
  @Autowired ApiKeyService apiKeys;
  @Autowired JsonMapper json;

  private RestClient http;
  private JwtCodec jwt;

  @BeforeEach
  void setUp() {
    http =
        RestClient.builder()
            .baseUrl("http://localhost:" + port)
            .defaultStatusHandler(status -> true, (request, response) -> {})
            .build();
    jwt = new JwtCodec(json);
  }

  @Test
  void rejectsUnauthenticatedApiAndGraphQlWhileKeepingHealthAndStaticPagesPublic() {
    ResponseEntity<Map<String, Object>> api =
        http.get().uri("/api/v1/sessions/kinds").retrieve().toEntity(JSON);
    assertThat(api.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(api.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    assertThat(api.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");

    ResponseEntity<Map<String, Object>> graphql =
        http.post()
            .uri("/graphql")
            .contentType(APPLICATION_JSON)
            .body(Map.of("query", "{ sessionKinds }"))
            .retrieve()
            .toEntity(JSON);
    assertThat(graphql.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(graphql.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

    ResponseEntity<Map<String, Object>> health =
        http.get().uri("/actuator/health").retrieve().toEntity(JSON);
    assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);

    ResponseEntity<String> hostPage =
        http.get().uri("/host.html").retrieve().toEntity(String.class);
    assertThat(hostPage.getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  @Test
  void authenticatesApiKeysIsolatesTenantsIgnoresTenantHeaderAndBlocksRevokedKeys() {
    Tenant tenantA = tenants.create("sec-a-" + shortId(), "Tenant A");
    Tenant tenantB = tenants.create("sec-b-" + shortId(), "Tenant B");
    CreatedApiKey keyA = apiKeys.createForTenant(tenantA.getId(), "Key A");
    CreatedApiKey keyB = apiKeys.createForTenant(tenantB.getId(), "Key B");

    // Authenticate with Authorization: Bearer and verify principal + spoofed X-Tenant-Id ignored.
    ResponseEntity<Map<String, Object>> me =
        http.get()
            .uri("/api/v1/auth/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
            .header("X-Tenant-Id", tenantB.getId().toString())
            .retrieve()
            .toEntity(JSON);
    assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(me.getBody())
        .containsEntry("method", "api-key")
        .containsEntry("tenantId", tenantA.getId().toString())
        .containsEntry("keyId", keyA.key().id().toString())
        .containsEntry("name", "Key A");

    // Tenant A creates a session via Bearer and reads it via X-Api-Key.
    ResponseEntity<Map<String, Object>> created =
        http.post()
            .uri("/api/v1/sessions")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
            .contentType(APPLICATION_JSON)
            .body(Map.of("kind", "poll"))
            .retrieve()
            .toEntity(JSON);
    assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    String sessionId = (String) created.getBody().get("id");

    ResponseEntity<Map<String, Object>> readByA =
        http.get()
            .uri("/api/v1/sessions/{id}", sessionId)
            .header("X-Api-Key", keyA.secretKey())
            .retrieve()
            .toEntity(JSON);
    assertThat(readByA.getStatusCode()).isEqualTo(HttpStatus.OK);

    // Tenant B cannot see Tenant A's session even when spoofing X-Tenant-Id.
    ResponseEntity<Map<String, Object>> readByB =
        http.get()
            .uri("/api/v1/sessions/{id}", sessionId)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyB.secretKey())
            .header("X-Tenant-Id", tenantA.getId().toString())
            .retrieve()
            .toEntity(JSON);
    assertThat(readByB.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

    // Supplying both Authorization and X-Api-Key is rejected.
    ResponseEntity<Map<String, Object>> ambiguous =
        http.get()
            .uri("/api/v1/auth/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
            .header("X-Api-Key", keyB.secretKey())
            .retrieve()
            .toEntity(JSON);
    assertThat(ambiguous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

    // Revoking key A immediately blocks further requests.
    try (TenantScope.Handle _ = TenantScope.bind(tenantA.getId())) {
      apiKeys.revoke(keyA.key().id());
    }
    ResponseEntity<Map<String, Object>> afterRevoke =
        http.get()
            .uri("/api/v1/auth/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
            .retrieve()
            .toEntity(JSON);
    assertThat(afterRevoke.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(afterRevoke.getHeaders().getContentType())
        .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
  }

  @Test
  void participantJwtCanVoteInItsTenantAndCannotPerformOperatorActions() {
    Tenant tenantA = tenants.create("part-a-" + shortId(), "Participant Tenant A");
    Tenant tenantB = tenants.create("part-b-" + shortId(), "Participant Tenant B");
    CreatedApiKey keyA = apiKeys.createForTenant(tenantA.getId(), "Host A");
    CreatedApiKey keyB = apiKeys.createForTenant(tenantB.getId(), "Host B");

    // Host A creates a poll session + open interaction; Host B creates another session.
    String sessionA = createSession(keyA.secretKey());
    String sessionB = createSession(keyB.secretKey());
    String interactionA = createAndOpenPoll(keyA.secretKey(), sessionA);

    // Host A mints a participant JWT.
    UUID participantId = UUID.randomUUID();
    ResponseEntity<Map<String, Object>> minted =
        http.post()
            .uri("/api/v1/auth/participant-token")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + keyA.secretKey())
            .contentType(APPLICATION_JSON)
            .body(Map.of("participantId", participantId))
            .retrieve()
            .toEntity(JSON);
    assertThat(minted.getStatusCode()).isEqualTo(HttpStatus.OK);
    String token = (String) minted.getBody().get("token");
    assertThat(minted.getBody())
        .containsEntry("participantId", participantId.toString())
        .containsEntry("tenantId", tenantA.getId().toString());

    // Participant inspects identity, reads Tenant A's session, and votes.
    ResponseEntity<Map<String, Object>> me =
        http.get()
            .uri("/api/v1/auth/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .retrieve()
            .toEntity(JSON);
    assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(me.getBody())
        .containsEntry("method", "participant-jwt")
        .containsEntry("tenantId", tenantA.getId().toString())
        .containsEntry("participantId", participantId.toString());

    String voteId = UUID.randomUUID().toString();
    await()
        .untilAsserted(() ->
            assertThat(
                    http.post()
                        .uri("/api/v1/interactions/{id}/votes", interactionA)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(APPLICATION_JSON)
                        .body(
                            Map.of(
                                "voteId", voteId,
                                "participantId", participantId,
                                "choice", "1"))
                        .retrieve()
                        .toBodilessEntity()
                        .getStatusCode())
                .isEqualTo(HttpStatus.ACCEPTED));

    // Participant cannot spoof another participantId when voting over REST or GraphQL.
    UUID otherParticipant = UUID.randomUUID();
    ResponseEntity<Map<String, Object>> spoofedRestVote =
        http.post()
            .uri("/api/v1/interactions/{id}/votes", interactionA)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .contentType(APPLICATION_JSON)
            .body(
                Map.of(
                    "voteId",
                    UUID.randomUUID().toString(),
                    "participantId",
                    otherParticipant,
                    "choice",
                    "2"))
            .retrieve()
            .toEntity(JSON);
    assertThat(spoofedRestVote.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(spoofedRestVote.getHeaders().getContentType())
        .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);

    ResponseEntity<Map<String, Object>> spoofedGqlVote =
        http.post()
            .uri("/graphql")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .contentType(APPLICATION_JSON)
            .body(
                Map.of(
                    "query",
                    "mutation($input: CastVoteInput!) { castVote(input: $input) { voteId } }",
                    "variables",
                    Map.of(
                        "input",
                        Map.of(
                            "interactionId",
                            interactionA,
                            "voteId",
                            UUID.randomUUID().toString(),
                            "participantId",
                            otherParticipant.toString(),
                            "choice",
                            "2"))))
            .retrieve()
            .toEntity(JSON);
    assertThat(spoofedGqlVote.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(spoofedGqlVote.getBody().get("errors").toString()).contains("FORBIDDEN");

    // Participant cannot see Tenant B's session.
    ResponseEntity<Map<String, Object>> crossTenant =
        http.get()
            .uri("/api/v1/sessions/{id}", sessionB)
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .retrieve()
            .toEntity(JSON);
    assertThat(crossTenant.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

    // Participant is blocked from operator endpoints on both REST and GraphQL.
    for (String forbiddenPath : List.of("/api/v1/api-keys")) {
      ResponseEntity<Map<String, Object>> res =
          http.get()
              .uri(forbiddenPath)
              .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
              .retrieve()
              .toEntity(JSON);
      assertThat(res.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
      assertThat(res.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    }

    ResponseEntity<Map<String, Object>> mintForbidden =
        http.post()
            .uri("/api/v1/auth/participant-token")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .retrieve()
            .toEntity(JSON);
    assertThat(mintForbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

    ResponseEntity<Map<String, Object>> createSessionForbidden =
        http.post()
            .uri("/api/v1/sessions")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .contentType(APPLICATION_JSON)
            .body(Map.of("kind", "poll"))
            .retrieve()
            .toEntity(JSON);
    assertThat(createSessionForbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

    ResponseEntity<Map<String, Object>> gqlForbidden =
        http.post()
            .uri("/graphql")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .contentType(APPLICATION_JSON)
            .body(Map.of("query", "{ apiKeys { id } }"))
            .retrieve()
            .toEntity(JSON);
    assertThat(gqlForbidden.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(gqlForbidden.getBody().get("errors").toString()).contains("FORBIDDEN");
  }

  @Test
  void verifiesExternalJwtByUuidOrSlugAndRejectsInvalidClaims() {
    Tenant tenant = tenants.create("ext-" + shortId(), "External Tenant");
    Instant exp = Instant.now().plusSeconds(300);

    String byUuid =
        jwt.signHs256(
            Map.of(
                "iss",
                EXTERNAL_ISSUER,
                "sub",
                "usr_123",
                "tenant_id",
                tenant.getId().toString(),
                "exp",
                exp.getEpochSecond()),
            EXTERNAL_SECRET);

    ResponseEntity<Map<String, Object>> meUuid =
        http.get()
            .uri("/api/v1/auth/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + byUuid)
            .header("X-Tenant-Id", UUID.randomUUID().toString())
            .retrieve()
            .toEntity(JSON);
    assertThat(meUuid.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(meUuid.getBody())
        .containsEntry("method", "external-jwt")
        .containsEntry("tenantId", tenant.getId().toString())
        .containsEntry("subject", "usr_123")
        .containsEntry("issuer", EXTERNAL_ISSUER);

    String bySlug =
        jwt.signHs256(
            Map.of(
                "iss",
                EXTERNAL_ISSUER,
                "sub",
                "usr_slug",
                "tenant_id",
                tenant.getSlug(),
                "exp",
                exp.getEpochSecond()),
            EXTERNAL_SECRET);
    ResponseEntity<Map<String, Object>> meSlug =
        http.get()
            .uri("/api/v1/auth/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + bySlug)
            .retrieve()
            .toEntity(JSON);
    assertThat(meSlug.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(meSlug.getBody()).containsEntry("tenantId", tenant.getId().toString());

    String wrongIssuer =
        jwt.signHs256(
            Map.of(
                "iss",
                "https://other.example.test",
                "sub",
                "usr_123",
                "tenant_id",
                tenant.getId().toString(),
                "exp",
                exp.getEpochSecond()),
            EXTERNAL_SECRET);
    assertUnauthorized(wrongIssuer);

    String expired =
        jwt.signHs256(
            Map.of(
                "iss",
                EXTERNAL_ISSUER,
                "sub",
                "usr_123",
                "tenant_id",
                tenant.getId().toString(),
                "exp",
                Instant.now().minusSeconds(10).getEpochSecond()),
            EXTERNAL_SECRET);
    assertUnauthorized(expired);

    String unknownTenant =
        jwt.signHs256(
            Map.of(
                "iss",
                EXTERNAL_ISSUER,
                "sub",
                "usr_123",
                "tenant_id",
                UUID.randomUUID().toString(),
                "exp",
                exp.getEpochSecond()),
            EXTERNAL_SECRET);
    assertUnauthorized(unknownTenant);
  }

  @Test
  void enforcesConfiguredCorsAllowedOrigins() {
    ResponseEntity<Void> allowed =
        http.method(HttpMethod.OPTIONS)
            .uri("/api/v1/sessions")
            .header(HttpHeaders.ORIGIN, "https://embed.example.test")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization, Content-Type")
            .retrieve()
            .toBodilessEntity();
    assertThat(allowed.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(allowed.getHeaders().getAccessControlAllowOrigin())
        .isEqualTo("https://embed.example.test");

    ResponseEntity<Void> rejected =
        http.method(HttpMethod.OPTIONS)
            .uri("/api/v1/sessions")
            .header(HttpHeaders.ORIGIN, "https://evil.example.test")
            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
            .retrieve()
            .toBodilessEntity();
    assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(rejected.getHeaders().getAccessControlAllowOrigin()).isNull();
  }

  private void assertUnauthorized(String token) {
    ResponseEntity<Map<String, Object>> response =
        http.get()
            .uri("/api/v1/auth/me")
            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
            .retrieve()
            .toEntity(JSON);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(response.getHeaders().getContentType())
        .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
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
                        Map.of("question", "Tea or coffee?", "options", List.of("Tea", "Coffee"))))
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

  private static String shortId() {
    return UUID.randomUUID().toString().substring(0, 8);
  }
}
