package io.github.olly_org.olly.integration;

import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.room.RoomRoundRevealed;
import io.github.olly_org.olly.session.InteractionClosed;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.session.SessionClosed;
import io.github.olly_org.olly.session.SessionCreated;
import io.github.olly_org.olly.voting.InteractionResultFinalized;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Maps internal Olly domain events to CNCF CloudEvents v1.0 envelopes. */
@Component
public class CloudEventMapper {

  public MappedCloudEvent from(SessionCreated event) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("sessionId", event.sessionId().toString());
    data.put("tenantId", event.tenantId().toString());
    data.put("kind", event.kind().id());
    data.put("joinCode", event.joinCode());
    data.put("createdAt", event.createdAt().toString());
    return mapped(
        event.tenantId(),
        CloudEventTypes.SESSION_CREATED,
        "sessions/" + event.sessionId(),
        event.createdAt(),
        data);
  }

  public MappedCloudEvent from(SessionClosed event) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("sessionId", event.sessionId().toString());
    data.put("tenantId", event.tenantId().toString());
    data.put("kind", event.kind().id());
    data.put("closedAt", event.closedAt().toString());
    return mapped(
        event.tenantId(),
        CloudEventTypes.SESSION_CLOSED,
        "sessions/" + event.sessionId(),
        event.closedAt(),
        data);
  }

  public MappedCloudEvent from(InteractionOpened event) {
    // Quiz answer keys (correctChoice) stay hidden until the interaction closes.
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("interactionId", event.interactionId().toString());
    data.put("sessionId", event.sessionId().toString());
    data.put("tenantId", event.tenantId().toString());
    data.put("kind", event.kind().id());
    data.put("choices", event.choices().stream().sorted().toList());
    data.put("openedAt", event.openedAt().toString());
    return mapped(
        event.tenantId(),
        CloudEventTypes.INTERACTION_OPENED,
        "interactions/" + event.interactionId(),
        event.openedAt(),
        data);
  }

  public MappedCloudEvent from(InteractionClosed event) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("interactionId", event.interactionId().toString());
    data.put("tenantId", event.tenantId().toString());
    data.put("closedAt", event.closedAt().toString());
    return mapped(
        event.tenantId(),
        CloudEventTypes.INTERACTION_CLOSED,
        "interactions/" + event.interactionId(),
        event.closedAt(),
        data);
  }

  public MappedCloudEvent from(InteractionResultFinalized event) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("interactionId", event.interactionId().toString());
    if (event.sessionId() != null) {
      data.put("sessionId", event.sessionId().toString());
    }
    data.put("tenantId", event.tenantId().toString());
    data.put("counts", new TreeMap<>(event.counts()));
    data.put("winners", List.copyOf(event.winners()));
    data.put("pointsAwarded", stringifyUuidKeys(event.pointsAwarded()));
    data.put("finalizedAt", event.finalizedAt().toString());
    return mapped(
        event.tenantId(),
        CloudEventTypes.INTERACTION_RESULT_FINALIZED,
        "interactions/" + event.interactionId(),
        event.finalizedAt(),
        data);
  }

  public MappedCloudEvent from(RoomRoundRevealed event) {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("roomId", event.roomId().toString());
    data.put("sessionId", event.sessionId().toString());
    data.put("tenantId", event.tenantId().toString());
    data.put("kind", event.kind().id());
    data.put("version", event.version());
    data.put("pointsAwarded", stringifyUuidKeys(event.pointsAwarded()));
    data.put("revealedAt", event.revealedAt().toString());
    return mapped(
        event.tenantId(),
        CloudEventTypes.ROOM_ROUND_REVEALED,
        "rooms/" + event.roomId(),
        event.revealedAt(),
        data);
  }

  private static MappedCloudEvent mapped(
      UUID tenantId, String type, String subject, Instant time, Map<String, Object> data) {
    CloudEvent event =
        new CloudEvent(
            CloudEvent.SPEC_VERSION,
            Ids.newId().toString(),
            "/tenants/" + tenantId,
            type,
            time,
            CloudEvent.JSON_CONTENT_TYPE,
            subject,
            data);
    return new MappedCloudEvent(tenantId, event);
  }

  private static Map<String, Long> stringifyUuidKeys(Map<UUID, Long> points) {
    Map<String, Long> out = new TreeMap<>();
    points.forEach((participantId, score) -> out.put(participantId.toString(), score));
    return out;
  }
}
