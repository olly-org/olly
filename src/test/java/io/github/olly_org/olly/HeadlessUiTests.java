package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "olly.ui.enabled=false")
class HeadlessUiTests {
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

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/host.html",
        "/play.html",
        "/room-host.html",
        "/room-play.html",
        "/olly.css",
        "/qr.js"
      })
  void returnsNotFoundForBuiltInUiAssetsWhenDisabled(String path) {
    ResponseEntity<String> response = http.get().uri(path).retrieve().toEntity(String.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void keepsRestGraphQlAndHealthEndpointsServingInHeadlessMode() {
    ResponseEntity<String> rest =
        http.get().uri("/api/v1/session-kinds").retrieve().toEntity(String.class);
    assertThat(rest.getStatusCode()).isEqualTo(HttpStatus.OK);

    ResponseEntity<Map<String, Object>> graphql =
        http.post()
            .uri("/graphql")
            .contentType(APPLICATION_JSON)
            .body(Map.of("query", "{ sessionKinds { id } }"))
            .retrieve()
            .toEntity(JSON);
    assertThat(graphql.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(graphql.getBody()).doesNotContainKey("errors");

    ResponseEntity<Map<String, Object>> health =
        http.get().uri("/actuator/health").retrieve().toEntity(JSON);
    assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
  }
}
