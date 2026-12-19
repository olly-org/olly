package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StaticPagesTests {
  @Value("${local.server.port}")
  int port;

  @ParameterizedTest
  @CsvSource({
    "/host.html, Olly host",
    "/play.html, Olly",
    "/room-host.html, Olly prompt host",
    "/room-play.html, Olly prompt"
  })
  void servesThePages(String path, String title) {
    ResponseEntity<String> page =
        RestClient.create("http://localhost:" + port)
            .get()
            .uri(path)
            .retrieve()
            .toEntity(String.class);

    assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(page.getHeaders().getContentType().isCompatibleWith(MediaType.TEXT_HTML)).isTrue();
    assertThat(page.getBody()).contains("<title>" + title + "</title>");
  }

  @org.junit.jupiter.api.Test
  void servesQrModule() {
    ResponseEntity<String> script =
        RestClient.create("http://localhost:" + port)
            .get()
            .uri("/qr.js")
            .retrieve()
            .toEntity(String.class);

    assertThat(script.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(script.getBody()).contains("export function renderQrSvg");
  }
}
