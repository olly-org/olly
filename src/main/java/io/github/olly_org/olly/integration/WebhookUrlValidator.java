package io.github.olly_org.olly.integration;

import io.github.olly_org.olly.OllyProperties;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Validates outbound webhook URLs against SSRF targets both at registration time and immediately
 * before dispatch. Requires {@code https://} and globally routable IPv4/IPv6 addresses unless
 * {@code olly.integration.allow-private-webhook-urls=true}.
 */
@Component
public class WebhookUrlValidator {
  static final int MAX_URL_LENGTH = 2048;

  private final boolean allowPrivateUrls;
  private final AddressResolver resolver;

  @Autowired
  WebhookUrlValidator(OllyProperties olly) {
    this(olly.integration().allowPrivateWebhookUrls(), InetAddress::getAllByName);
  }

  WebhookUrlValidator(boolean allowPrivateUrls, AddressResolver resolver) {
    this.allowPrivateUrls = allowPrivateUrls;
    this.resolver = resolver;
  }

  /**
   * Validates and normalizes {@code rawUrl}, throwing {@link InvalidWebhookUrlException} if unsafe.
   */
  public URI validate(String rawUrl) {
    if (rawUrl == null || rawUrl.isBlank()) {
      throw new InvalidWebhookUrlException("Webhook URL must not be blank.");
    }
    String trimmed = rawUrl.strip();
    if (trimmed.length() > MAX_URL_LENGTH) {
      throw new InvalidWebhookUrlException(
          "Webhook URL must be at most " + MAX_URL_LENGTH + " characters.");
    }
    URI uri;
    try {
      uri = URI.create(trimmed);
    } catch (IllegalArgumentException e) {
      throw new InvalidWebhookUrlException("Webhook URL is not a valid URI.");
    }

    String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
    if (allowPrivateUrls) {
      if (!"https".equals(scheme) && !"http".equals(scheme)) {
        throw new InvalidWebhookUrlException("Webhook URL must use https or http.");
      }
    } else if (!"https".equals(scheme)) {
      throw new InvalidWebhookUrlException("Webhook URL must use https.");
    }

    if (uri.getRawUserInfo() != null) {
      throw new InvalidWebhookUrlException("Webhook URL must not contain credentials.");
    }

    String host = uri.getHost();
    if (host == null || host.isBlank()) {
      throw new InvalidWebhookUrlException("Webhook URL must include a host.");
    }
    if (uri.getPort() != -1 && (uri.getPort() < 1 || uri.getPort() > 65535)) {
      throw new InvalidWebhookUrlException("Webhook URL port is out of range.");
    }

    if (!allowPrivateUrls) {
      String lowerHost = host.toLowerCase(Locale.ROOT);
      if (lowerHost.equals("localhost")
          || lowerHost.endsWith(".localhost")
          || lowerHost.endsWith(".local")
          || lowerHost.endsWith(".internal")) {
        throw new InvalidWebhookUrlException("Webhook URL host '" + host + "' is not allowed.");
      }

      InetAddress[] addresses;
      try {
        addresses = resolver.resolve(host);
      } catch (UnknownHostException e) {
        throw new InvalidWebhookUrlException("Webhook host '" + host + "' could not be resolved.");
      }
      if (addresses == null || addresses.length == 0) {
        throw new InvalidWebhookUrlException(
            "Webhook host '" + host + "' resolved to no addresses.");
      }
      for (InetAddress address : addresses) {
        if (isBlockedAddress(address)) {
          throw new InvalidWebhookUrlException(
              "Webhook URL resolves to a private or reserved network address.");
        }
      }
    }
    return uri;
  }

  static boolean isBlockedAddress(InetAddress address) {
    if (address.isAnyLocalAddress()
        || address.isLoopbackAddress()
        || address.isLinkLocalAddress()
        || address.isSiteLocalAddress()
        || address.isMulticastAddress()) {
      return true;
    }
    byte[] bytes = address.getAddress();
    if (bytes.length == 4) {
      return isBlockedIpv4(bytes[0], bytes[1], bytes[2], bytes[3]);
    }
    if (bytes.length == 16) {
      // Unique local addresses fc00::/7
      if ((bytes[0] & 0xFE) == 0xFC) {
        return true;
      }
      // IPv4-mapped ::ffff:0:0/96
      if (isZeroPrefix(bytes, 10) && (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF) {
        return isBlockedIpv4(bytes[12], bytes[13], bytes[14], bytes[15]);
      }
      // IPv4-compatible ::/96
      if (isZeroPrefix(bytes, 12)) {
        return isBlockedIpv4(bytes[12], bytes[13], bytes[14], bytes[15]);
      }
      // NAT64 well-known prefix 64:ff9b::/96
      if ((bytes[0] & 0xFF) == 0x00
          && (bytes[1] & 0xFF) == 0x64
          && (bytes[2] & 0xFF) == 0xFF
          && (bytes[3] & 0xFF) == 0x9B
          && isZeroRange(bytes, 4, 12)) {
        return isBlockedIpv4(bytes[12], bytes[13], bytes[14], bytes[15]);
      }
    }
    return false;
  }

  private static boolean isBlockedIpv4(byte raw0, byte raw1, byte raw2, byte raw3) {
    int b0 = raw0 & 0xFF;
    int b1 = raw1 & 0xFF;
    int b2 = raw2 & 0xFF;
    // 0.0.0.0/8 (this network)
    if (b0 == 0) {
      return true;
    }
    // 10.0.0.0/8 (RFC 1918)
    if (b0 == 10) {
      return true;
    }
    // 100.64.0.0/10 (CGNAT, RFC 6598)
    if (b0 == 100 && (b1 & 0xC0) == 64) {
      return true;
    }
    // 127.0.0.0/8 (loopback)
    if (b0 == 127) {
      return true;
    }
    // 169.254.0.0/16 (link-local / cloud metadata)
    if (b0 == 169 && b1 == 254) {
      return true;
    }
    // 172.16.0.0/12 (RFC 1918)
    if (b0 == 172 && b1 >= 16 && b1 <= 31) {
      return true;
    }
    // 192.0.0.0/24 (IETF protocol assignments)
    if (b0 == 192 && b1 == 0 && b2 == 0) {
      return true;
    }
    // 192.168.0.0/16 (RFC 1918)
    if (b0 == 192 && b1 == 168) {
      return true;
    }
    // 198.18.0.0/15 (benchmarking)
    if (b0 == 198 && (b1 == 18 || b1 == 19)) {
      return true;
    }
    // 224.0.0.0/4 (multicast) and 240.0.0.0/4 (reserved + broadcast 255.255.255.255)
    return b0 >= 224;
  }

  private static boolean isZeroPrefix(byte[] bytes, int length) {
    return isZeroRange(bytes, 0, length);
  }

  private static boolean isZeroRange(byte[] bytes, int from, int to) {
    for (int i = from; i < to; i++) {
      if (bytes[i] != 0) {
        return false;
      }
    }
    return true;
  }

  @FunctionalInterface
  interface AddressResolver {
    InetAddress[] resolve(String host) throws UnknownHostException;
  }
}
