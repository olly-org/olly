package io.github.olly_org.olly.room.prompt;

import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.room.RoomInputException;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Basic moderation for user-written prompt submissions that are displayed publicly. Cleans control
 * characters and whitespace, enforces length limits and rejects blocked terms without logging or
 * echoing the rejected text.
 */
@Component
class TextModerator {
  static final int MAX_LENGTH = 200;

  private static final Pattern CONTROL_CHARS = Pattern.compile("[\\p{Cntrl}&&[^\\t\\n\\r]]");
  private static final Pattern WHITESPACE = Pattern.compile("\\s+");
  private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");

  private static final Set<String> DEFAULT_BLOCKED =
      Set.of("fuck", "shit", "bitch", "asshole", "bastard", "cunt", "dick", "slut", "whore");

  private final Set<String> blockedTerms;

  @Autowired
  TextModerator(OllyProperties properties) {
    this(properties.room().blockedWords());
  }

  TextModerator(Collection<String> extraBlockedWords) {
    Set<String> terms = new HashSet<>(DEFAULT_BLOCKED);
    if (extraBlockedWords != null) {
      for (String word : extraBlockedWords) {
        if (word != null && !word.isBlank()) {
          String normalized = normalizeToken(word);
          if (!normalized.isEmpty()) {
            terms.add(normalized);
          }
        }
      }
    }
    this.blockedTerms = Set.copyOf(terms);
  }

  /**
   * Validates and normalizes a submitted answer.
   *
   * @throws RoomInputException if the submission is empty, too long or fails moderation
   */
  String moderate(String raw) {
    if (raw == null) {
      throw new RoomInputException("Submission text is required.");
    }
    String cleaned =
        WHITESPACE.matcher(CONTROL_CHARS.matcher(raw).replaceAll("")).replaceAll(" ").strip();
    if (cleaned.isEmpty()) {
      throw new RoomInputException("Submission text must not be blank.");
    }
    if (cleaned.length() > MAX_LENGTH) {
      throw new RoomInputException("Submission text can be at most " + MAX_LENGTH + " characters.");
    }
    String[] tokens = NON_ALNUM.split(foldLeetspeak(cleaned.toLowerCase(Locale.ROOT)));
    for (String token : tokens) {
      if (!token.isEmpty() && blockedTerms.contains(token)) {
        throw new RoomInputException("Submission was rejected by moderation.");
      }
    }
    return cleaned;
  }

  private static String normalizeToken(String raw) {
    return NON_ALNUM.matcher(foldLeetspeak(raw.toLowerCase(Locale.ROOT))).replaceAll("");
  }

  private static String foldLeetspeak(String text) {
    StringBuilder out = new StringBuilder(text.length());
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      out.append(
          switch (c) {
            case '0' -> 'o';
            case '1' -> 'i';
            case '3' -> 'e';
            case '4', '@' -> 'a';
            case '5', '$' -> 's';
            case '7' -> 't';
            default -> c;
          });
    }
    return out.toString();
  }
}
