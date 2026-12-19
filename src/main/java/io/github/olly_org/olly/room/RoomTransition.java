package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Result of a state transition in a {@link RoomGame}.
 *
 * @param state the updated immutable game state
 * @param nextDeadline absolute instant when {@link RoomGame#onTick} should next run, or null
 * @param pointsAwarded points earned in this transition, keyed by participant id
 */
public record RoomTransition<S>(S state, Instant nextDeadline, Map<UUID, Long> pointsAwarded) {
  public RoomTransition {
    Objects.requireNonNull(state, "state");
    pointsAwarded = pointsAwarded == null ? Map.of() : Map.copyOf(pointsAwarded);
  }

  public static <S> RoomTransition<S> of(S state) {
    return new RoomTransition<>(state, null, Map.of());
  }

  public static <S> RoomTransition<S> withDeadline(S state, Instant nextDeadline) {
    return new RoomTransition<>(state, nextDeadline, Map.of());
  }

  public static <S> RoomTransition<S> withPoints(
      S state, Instant nextDeadline, Map<UUID, Long> pointsAwarded) {
    return new RoomTransition<>(state, nextDeadline, pointsAwarded);
  }

  public Optional<Instant> deadline() {
    return Optional.ofNullable(nextDeadline);
  }
}
