package io.github.olly_org.olly.room;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/** Generates opaque host and resume tokens and compares their SHA-256 digests in constant time. */
final class RoomTokens {
  private static final SecureRandom RANDOM = new SecureRandom();
  private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
  private static final HexFormat HEX = HexFormat.of();
  private static final int TOKEN_BYTES = 32;

  private RoomTokens() {}

  static String generate() {
    byte[] bytes = new byte[TOKEN_BYTES];
    RANDOM.nextBytes(bytes);
    return BASE64.encodeToString(bytes);
  }

  static String hash(String token) {
    if (token == null || token.isBlank()) {
      throw new InvalidRoomTokenException("Room token must not be blank.");
    }
    try {
      MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
      return HEX.formatHex(sha256.digest(token.strip().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 not available", e);
    }
  }

  static boolean matches(String expectedHash, String candidateHash) {
    if (expectedHash == null || candidateHash == null) {
      return false;
    }
    return MessageDigest.isEqual(
        expectedHash.getBytes(StandardCharsets.UTF_8),
        candidateHash.getBytes(StandardCharsets.UTF_8));
  }
}
