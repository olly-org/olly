package io.github.olly_org.olly.voting.stage;

import java.util.List;
import java.util.Map;

/**
 * The value with the most votes wins. A tie lists every tied value, leaving the host to break it;
 * with no votes there is no winner.
 */
final class PluralityResolver implements Resolver {
  @Override
  public Outcome resolve(Map<String, Long> counts) {
    long most = counts.values().stream().mapToLong(Long::longValue).max().orElse(0);
    if (most == 0) {
      return new Outcome(List.of());
    }
    return new Outcome(
        counts.entrySet().stream()
            .filter(entry -> entry.getValue() == most)
            .map(Map.Entry::getKey)
            .sorted()
            .toList());
  }
}
