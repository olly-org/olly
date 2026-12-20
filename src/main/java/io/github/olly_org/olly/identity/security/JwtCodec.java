package io.github.olly_org.olly.identity.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Compact HS256 JWT signer and verifier built on standard JDK cryptography. Rejects unsigned or
 * non-HS256 tokens, verifies HMAC signatures in constant time, and enforces {@code exp} and {@code
 * nbf}.
 */
public final class JwtCodec {
  private static final String ALGORITHM = "HS256";
  private static final String MAC_ALGORITHM = "HmacSHA256";
  private static final int MAX_TOKEN_LENGTH = 8_192;
  private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
  private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
  private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

  private final JsonMapper json;

  public JwtCodec(JsonMapper json) {
    this.json = json;
  }

  /** Signs {@code claims} with HS256 using {@code secret}. */
  public String signHs256(Map<String, Object> claims, byte[] secret) {
    Map<String, Object> header = Map.of("alg", ALGORITHM, "typ", "JWT");
    String encodedHeader = URL_ENCODER.encodeToString(json.writeValueAsBytes(header));
    String encodedPayload = URL_ENCODER.encodeToString(json.writeValueAsBytes(claims));
    String signingInput = encodedHeader + "." + encodedPayload;
    byte[] signature = hmacSha256(signingInput.getBytes(StandardCharsets.UTF_8), secret);
    return signingInput + "." + URL_ENCODER.encodeToString(signature);
  }

  /**
   * Verifies an HS256 JWT against {@code secret} at {@code now}. Tokens must carry a numeric {@code
   * exp} strictly after {@code now} and, if present, a numeric {@code nbf} not after {@code now}.
   */
  public Optional<VerifiedJwt> verifyHs256(String token, byte[] secret, Instant now) {
    if (token == null || token.isBlank() || token.length() > MAX_TOKEN_LENGTH) {
      return Optional.empty();
    }
    int firstDot = token.indexOf('.');
    if (firstDot <= 0) {
      return Optional.empty();
    }
    int secondDot = token.indexOf('.', firstDot + 1);
    if (secondDot <= firstDot + 1 || secondDot >= token.length() - 1) {
      return Optional.empty();
    }
    if (token.indexOf('.', secondDot + 1) != -1) {
      return Optional.empty();
    }

    String headerPart = token.substring(0, firstDot);
    String payloadPart = token.substring(firstDot + 1, secondDot);
    String signaturePart = token.substring(secondDot + 1);

    byte[] headerBytes;
    byte[] payloadBytes;
    byte[] actualSignature;
    try {
      headerBytes = URL_DECODER.decode(headerPart);
      payloadBytes = URL_DECODER.decode(payloadPart);
      actualSignature = URL_DECODER.decode(signaturePart);
    } catch (IllegalArgumentException e) {
      return Optional.empty();
    }

    String signingInput = headerPart + "." + payloadPart;
    byte[] expectedSignature = hmacSha256(signingInput.getBytes(StandardCharsets.UTF_8), secret);
    if (!MessageDigest.isEqual(expectedSignature, actualSignature)) {
      return Optional.empty();
    }

    Map<String, Object> header;
    Map<String, Object> claims;
    try {
      header = json.readValue(headerBytes, MAP_TYPE);
      claims = json.readValue(payloadBytes, MAP_TYPE);
    } catch (RuntimeException e) {
      return Optional.empty();
    }

    if (!ALGORITHM.equals(header.get("alg"))) {
      return Optional.empty();
    }

    Optional<Instant> exp = extractInstant(claims.get("exp"));
    if (exp.isEmpty() || !now.isBefore(exp.get())) {
      return Optional.empty();
    }
    if (claims.containsKey("nbf")) {
      Optional<Instant> nbf = extractInstant(claims.get("nbf"));
      if (nbf.isEmpty() || now.isBefore(nbf.get())) {
        return Optional.empty();
      }
    }

    return Optional.of(new VerifiedJwt(Map.copyOf(header), Map.copyOf(claims)));
  }

  private static Optional<Instant> extractInstant(Object raw) {
    if (raw instanceof Number number) {
      return Optional.of(Instant.ofEpochSecond(number.longValue()));
    }
    return Optional.empty();
  }

  private static byte[] hmacSha256(byte[] input, byte[] secret) {
    try {
      Mac mac = Mac.getInstance(MAC_ALGORITHM);
      mac.init(new SecretKeySpec(secret, MAC_ALGORITHM));
      return mac.doFinal(input);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HMAC-SHA256 failed", e);
    }
  }

  /** Verified JWT header and payload claims. */
  public record VerifiedJwt(Map<String, Object> header, Map<String, Object> claims) {
    public Optional<String> stringClaim(String name) {
      Object value = claims.get(name);
      if (value instanceof String text && !text.isBlank()) {
        return Optional.of(text);
      }
      return Optional.empty();
    }
  }
}
