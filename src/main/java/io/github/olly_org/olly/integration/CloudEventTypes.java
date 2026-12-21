package io.github.olly_org.olly.integration;

import java.util.Set;

/** Reverse-DNS CloudEvents {@code type} constants emitted by Olly. */
public final class CloudEventTypes {
  public static final String WILDCARD = "*";
  public static final String SESSION_CREATED = "io.github.olly.session.created.v1";
  public static final String SESSION_CLOSED = "io.github.olly.session.closed.v1";
  public static final String INTERACTION_OPENED = "io.github.olly.interaction.opened.v1";
  public static final String INTERACTION_CLOSED = "io.github.olly.interaction.closed.v1";
  public static final String INTERACTION_RESULT_FINALIZED =
      "io.github.olly.interaction.result-finalized.v1";
  public static final String ROOM_ROUND_REVEALED = "io.github.olly.room.round-revealed.v1";

  public static final Set<String> ALL =
      Set.of(
          SESSION_CREATED,
          SESSION_CLOSED,
          INTERACTION_OPENED,
          INTERACTION_CLOSED,
          INTERACTION_RESULT_FINALIZED,
          ROOM_ROUND_REVEALED);

  private CloudEventTypes() {}

  public static boolean isSupportedSubscription(String eventType) {
    return WILDCARD.equals(eventType) || ALL.contains(eventType);
  }
}
