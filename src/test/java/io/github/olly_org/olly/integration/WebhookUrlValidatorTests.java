package io.github.olly_org.olly.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WebhookUrlValidatorTests {

  @Test
  void acceptsHttpsUrlResolvingToPublicIpv4AndIpv6() {
    WebhookUrlValidator validator =
        new WebhookUrlValidator(
            false,
            host ->
                new InetAddress[] {
                  InetAddress.getByName("93.184.216.34"),
                  InetAddress.getByName("2606:2800:220:1:248:1893:25c8:1946")
                });

    assertThat(validator.validate("https://hooks.example.com/olly").toString())
        .isEqualTo("https://hooks.example.com/olly");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "http://hooks.example.com/olly",
        "file:///etc/passwd",
        "ftp://hooks.example.com/olly",
        "https://user:pass@hooks.example.com/olly",
        "https://localhost/olly",
        "https://api.internal/olly",
        "https://service.local/olly",
        "not a url",
        ""
      })
  void rejectsUnsafeSchemesHostsAndSyntax(String url) {
    WebhookUrlValidator validator =
        new WebhookUrlValidator(
            false, host -> new InetAddress[] {InetAddress.getByName("93.184.216.34")});

    assertThatThrownBy(() -> validator.validate(url))
        .isInstanceOf(InvalidWebhookUrlException.class);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "127.0.0.1",
        "10.0.0.1",
        "172.16.0.1",
        "192.168.1.1",
        "169.254.169.254",
        "100.64.0.1",
        "0.0.0.0",
        "224.0.0.1",
        "255.255.255.255",
        "::1",
        "fe80::1",
        "fc00::1",
        "fd12:3456:789a::1",
        "ff02::1"
      })
  void blocksPrivateLoopbackMetadataAndReservedAddresses(String ip) {
    WebhookUrlValidator validator =
        new WebhookUrlValidator(false, host -> new InetAddress[] {InetAddress.getByName(ip)});

    assertThatThrownBy(() -> validator.validate("https://hooks.example.com/olly"))
        .isInstanceOf(InvalidWebhookUrlException.class);
  }

  @Test
  void blocksIpv4MappedIpv6AndMixedPublicPrivateDnsAnswers() throws Exception {
    byte[] mappedLoopback =
        new byte[] {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xff, (byte) 0xff, 127, 0, 0, 1};
    byte[] mappedMetadata =
        new byte[] {
          0,
          0,
          0,
          0,
          0,
          0,
          0,
          0,
          0,
          0,
          (byte) 0xff,
          (byte) 0xff,
          (byte) 169,
          (byte) 254,
          (byte) 169,
          (byte) 254
        };
    assertThat(WebhookUrlValidator.isBlockedAddress(InetAddress.getByAddress(mappedLoopback)))
        .isTrue();
    assertThat(WebhookUrlValidator.isBlockedAddress(InetAddress.getByAddress(mappedMetadata)))
        .isTrue();

    WebhookUrlValidator mixed =
        new WebhookUrlValidator(
            false,
            host ->
                new InetAddress[] {
                  InetAddress.getByName("93.184.216.34"), InetAddress.getByName("10.0.0.5")
                });
    assertThatThrownBy(() -> mixed.validate("https://rebind.example.com/hook"))
        .isInstanceOf(InvalidWebhookUrlException.class);

    WebhookUrlValidator unresolvable =
        new WebhookUrlValidator(
            false,
            host -> {
              throw new UnknownHostException(host);
            });
    assertThatThrownBy(() -> unresolvable.validate("https://missing.example.invalid/hook"))
        .isInstanceOf(InvalidWebhookUrlException.class);
  }

  @Test
  void allowsHttpAndLoopbackWhenAllowPrivateUrlsIsEnabled() {
    WebhookUrlValidator devValidator =
        new WebhookUrlValidator(
            true, host -> new InetAddress[] {InetAddress.getByName("127.0.0.1")});

    assertThat(devValidator.validate("http://127.0.0.1:9000/hook").toString())
        .isEqualTo("http://127.0.0.1:9000/hook");
    assertThatThrownBy(() -> devValidator.validate("ftp://127.0.0.1/hook"))
        .isInstanceOf(InvalidWebhookUrlException.class);
  }
}
