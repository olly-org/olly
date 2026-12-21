package io.github.olly_org.olly.integration;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Generates webhook signing secrets and signs/verifies payloads using Stripe-style HMAC-SHA256
 * signatures ({@code X-Olly-Signature: t=<epoch>,v1=<hex>}) over {@code <epoch>.<body>}.
 */
public final class WebhookSigner {
  public static final String SECRET_PREFIX = "whsec_";
  public static final String SIGNATURE_HEADER = "X-Olly-Signature";
  public static final String TIMESTAMP_HEADER = "X-Olly-Timestamp";
  public static final String WEBHOOK_ID_HEADER = "X-Olly-Webhook-Id";

  private static final String MAC_ALGORITHM = "HmacSHA256";
  private static final int SECRET_RANDOM_BYTES = 32;
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
  private static final HexFormat HEX = HexFormat.of();

  private WebhookSigner() {}

  public static String generateSecret() {
    byte[] bytes = new byte[SECRET_RANDOM_BYTES];
    RANDOM.nextBytes(bytes);
    return SECRET_PREFIX + BASE64.encodeToString(bytes);
  }

  /** Computes the {@value #SIGNATURE_HEADER} header value for {@code body} at {@code timestamp}. */
  public static String sign(String secret, Instant timestamp, byte[] body) {
    long epoch = timestamp.getEpochSecond();
    String digest = HEX.formatHex(computeMac(secret, epoch, body));
    return "t=" + epoch + ",v1=" + digest;
  }

  /**
   * Verifies {@code signatureHeader} against {@code secret} and {@code body}, rejecting timestamps
   * outside {@code tolerance} of {@code now}.
   */
  public static boolean verify(
      String secret, String signatureHeader, byte[] body, Instant now, Duration tolerance) {
    if (secret == null
        || secret.isBlank()
        || signatureHeader == null
        || signatureHeader.isBlank()
        || body == null
        || now == null
        || tolerance == null
        || tolerance.isNegative()) {
      return false;
    }

    Long epoch = null;
    List<String> signatures = new ArrayList<>();
    for (String part : signatureHeader.split(",")) {
      int eq = part.indexOf('=');
      if (eq <= 0 || eq >= part.length() - 1) {
        return false;
      }
      String key = part.substring(0, eq).strip();
      String value = part.substring(eq + 1).strip();
      if ("t".equals(key)) {
        if (epoch != null) {
          return false;
        }
        try {
          epoch = Long.parseLong(value);
        } catch (NumberFormatException e) {
          return false;
        }
      } else if ("v1".equals(key)) {
        signatures.add(value);
      }
    }

    if (epoch == null || signatures.isEmpty()) {
      return false;
    }
    if (Math.abs(now.getEpochSecond() - epoch) > tolerance.toSeconds()) {
      return false;
    }

    byte[] expected = computeMac(secret, epoch, body);
    for (String candidateHex : signatures) {
      byte[] candidate;
      try {
        candidate = HEX.parseHex(candidateHex);
      } catch (IllegalArgumentException e) {
        continue;
      }
      if (MessageDigest.isEqual(expected, candidate)) {
        return true;
      }
    }
    return false;
  }

  private static byte[] computeMac(String secret, long epochSeconds, byte[] body) {
    try {
      Mac mac = Mac.getInstance(MAC_ALGORITHM);
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), MAC_ALGORITHM));
      mac.update((epochSeconds + ".").getBytes(StandardCharsets.UTF_8));
      return mac.doFinal(body);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HMAC-SHA256 signing failed", e);
    }
  }
}
