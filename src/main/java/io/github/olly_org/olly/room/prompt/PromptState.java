package io.github.olly_org.olly.room.prompt;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Immutable state for one prompt-mode room, serialized into {@code RoomSnapshot}. */
record PromptState(
    Phase phase,
    int round,
    String prompt,
    int submitSeconds,
    int voteSeconds,
    Instant deadline,
    Map<UUID, String> players,
    Map<UUID, Long> scores,
    Map<String, Submission> submissions,
    Map<UUID, String> votes,
    List<String> winners,
    Map<UUID, Long> roundPoints) {

  enum Phase {
    LOBBY,
    SUBMITTING,
    VOTING,
    REVEAL,
    FINISHED
  }

  record Submission(String id, UUID authorId, String text, boolean hidden) {
    Submission withHidden(boolean hidden) {
      return new Submission(id, authorId, text, hidden);
    }

    Submission withText(String text) {
      return new Submission(id, authorId, text, hidden);
    }
  }

  PromptState {
    players = players == null ? Map.of() : new LinkedHashMap<>(players);
    scores = scores == null ? Map.of() : new LinkedHashMap<>(scores);
    submissions = submissions == null ? Map.of() : new LinkedHashMap<>(submissions);
    votes = votes == null ? Map.of() : new LinkedHashMap<>(votes);
    winners = winners == null ? List.of() : List.copyOf(winners);
    roundPoints = roundPoints == null ? Map.of() : new LinkedHashMap<>(roundPoints);
  }

  static PromptState initial() {
    return new PromptState(
        Phase.LOBBY,
        0,
        null,
        PromptGame.DEFAULT_SUBMIT_SECONDS,
        PromptGame.DEFAULT_VOTE_SECONDS,
        null,
        Map.of(),
        Map.of(),
        Map.of(),
        Map.of(),
        List.of(),
        Map.of());
  }
}
