package io.github.olly_org.olly.room;

import io.github.olly_org.olly.session.SessionKind;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Every registered {@link RoomGame}, by session kind. */
@Component
public class RoomGames {
  private final Map<SessionKind, RoomGame<?>> byKind;

  RoomGames(List<RoomGame<?>> games) {
    this.byKind =
        games.stream()
            .collect(
                Collectors.toUnmodifiableMap(
                    RoomGame::kind,
                    Function.identity(),
                    (first, second) -> {
                      throw new IllegalStateException(
                          "Two room games registered for session kind '" + first.kind() + "'.");
                    }));
  }

  public Optional<RoomGame<?>> find(SessionKind kind) {
    return Optional.ofNullable(byKind.get(kind));
  }

  public RoomGame<?> require(SessionKind kind) {
    RoomGame<?> game = byKind.get(kind);
    if (game == null) {
      throw new UnknownRoomGameException(kind, byKind.keySet());
    }
    return game;
  }

  public Collection<RoomGame<?>> all() {
    return byKind.values();
  }
}
