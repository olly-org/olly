package io.github.olly_org.olly.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class WebhookSignerTests {
  private static final Instant NOW = Instant.parse("2026-12-21T02:00:00Z");
  private static final byte[] BODY =
      "{\"specversion\":\"1.0\",\"type\":\"io.github.olly.session.created.v1\"}"
          .getBytes(StandardCharsets.UTF_8);

  @Test
  void generatesSecretSignsAndVerifiesStripeStyleSignature() {
    String secret = WebhookSigner.generateSecret();
    assertThat(secret).startsWith(WebhookSigner.SECRET_PREFIX).hasSizeGreaterThan(40);

    String header = WebhookSigner.sign(secret, NOW, BODY);
    assertThat(header).matches("^t=\\d+,v1=[0-9a-f]{64}$");

    assertThat(WebhookSigner.verify(secret, header, BODY, NOW, Duration.ofMinutes(5))).isTrue();
    assertThat(
            WebhookSigner.verify(secret, header, BODY, NOW.plusSeconds(300), Duration.ofMinutes(5)))
        .isTrue();
  }

  @Test
  void rejectsTamperedBodyWrongSecretExpiredTimestampAndMalformedHeaders() {
    String secret = WebhookSigner.generateSecret();
    String header = WebhookSigner.sign(secret, NOW, BODY);

    assertThat(
            WebhookSigner.verify(
                secret,
                header,
                "{\"tampered\":true}".getBytes(StandardCharsets.UTF_8),
                NOW,
                Duration.ofMinutes(5)))
        .isFalse();
    assertThat(
            WebhookSigner.verify(
                WebhookSigner.generateSecret(), header, BODY, NOW, Duration.ofMinutes(5)))
        .isFalse();
    assertThat(
            WebhookSigner.verify(secret, header, BODY, NOW.plusSeconds(301), Duration.ofMinutes(5)))
        .isFalse();
    assertThat(WebhookSigner.verify(secret, "v1=abcd", BODY, NOW, Duration.ofMinutes(5))).isFalse();
    assertThat(
            WebhookSigner.verify(secret, "t=notanumber,v1=abcd", BODY, NOW, Duration.ofMinutes(5)))
        .isFalse();
  }
}
