package io.github.olly_org.olly.room;

import java.util.Objects;
import java.util.UUID;

/** Who is viewing or acting on a room: either the host screen or one specific participant. */
public sealed interface Viewer permits Viewer.Host, Viewer.Player {
  static Viewer host() {
    return Host.INSTANCE;
  }

  static Viewer player(UUID participantId) {
    return new Player(participantId);
  }

  enum Host implements Viewer {
    INSTANCE
  }

  record Player(UUID participantId) implements Viewer {
    public Player {
      Objects.requireNonNull(participantId, "participantId");
    }
  }
}
