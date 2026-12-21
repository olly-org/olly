package io.github.olly_org.olly.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.room.JoinedRoom;
import io.github.olly_org.olly.room.OpenedRoom;
import io.github.olly_org.olly.room.RoomRoundRevealed;
import io.github.olly_org.olly.room.RoomService;
import io.github.olly_org.olly.room.RoomViewSnapshot;
import io.github.olly_org.olly.session.Interaction;
import io.github.olly_org.olly.session.InteractionClosed;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.session.InteractionService;
import io.github.olly_org.olly.session.Session;
import io.github.olly_org.olly.session.SessionClosed;
import io.github.olly_org.olly.session.SessionCreated;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.session.SessionService;
import io.github.olly_org.olly.voting.InteractionResultFinalized;
import io.github.olly_org.olly.voting.ingest.VoteService;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.modulith.events.ApplicationModuleListener;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(properties = "olly.voting.close-grace=50ms")
@Import(DomainEventPublicationTests.EventCaptureConfiguration.class)
class DomainEventPublicationTests {
  @Autowired SessionService sessions;
  @Autowired InteractionService interactions;
  @Autowired VoteService votes;
  @Autowired RoomService rooms;
  @Autowired JsonMapper json;
  @Autowired CapturingListener captured;

  @BeforeEach
  void clear() {
    captured.clear();
  }

  @Test
  void publishesSessionAndInteractionLifecycleAndFinalizedResultEvents() {
    Session session = sessions.create(SessionKind.POLL);
    await()
        .untilAsserted(() ->
            assertThat(captured.events())
                .anySatisfy(mapped -> {
                  assertThat(mapped.event().type()).isEqualTo(CloudEventTypes.SESSION_CREATED);
                  assertThat(mapped.event().data())
                      .containsEntry("sessionId", session.getId().toString())
                      .containsEntry("joinCode", session.getJoinCode());
                }));

    Interaction interaction =
        interactions.create(
            session.getId(),
            InteractionKind.POLL,
            json.valueToTree(
                Map.of("question", "Tea or coffee?", "options", List.of("Tea", "Coffee"))));
    interactions.open(interaction.getId());

    UUID voter = UUID.randomUUID();
    await().untilAsserted(() -> votes.cast(interaction.getId(), UUID.randomUUID(), voter, "1"));

    interactions.close(interaction.getId());
    sessions.close(session.getId());

    await()
        .untilAsserted(() -> {
          assertThat(captured.events())
              .anySatisfy(mapped ->
                  assertThat(mapped.event().type()).isEqualTo(CloudEventTypes.INTERACTION_OPENED));
          assertThat(captured.events())
              .anySatisfy(mapped ->
                  assertThat(mapped.event().type()).isEqualTo(CloudEventTypes.INTERACTION_CLOSED));
          assertThat(captured.events())
              .anySatisfy(mapped -> {
                assertThat(mapped.event().type())
                    .isEqualTo(CloudEventTypes.INTERACTION_RESULT_FINALIZED);
                assertThat(mapped.event().data())
                    .containsEntry("interactionId", interaction.getId().toString())
                    .containsEntry("winners", List.of("1"));
              });
          assertThat(captured.events())
              .anySatisfy(mapped -> {
                assertThat(mapped.event().type()).isEqualTo(CloudEventTypes.SESSION_CLOSED);
                assertThat(mapped.event().data())
                    .containsEntry("sessionId", session.getId().toString());
              });
        });
  }

  @Test
  void publishesRoomRoundRevealedWhenPromptRoundScores() {
    Session session = sessions.create(SessionKind.PROMPT);
    OpenedRoom opened = rooms.openForSession(session.getId());
    JoinedRoom alice = rooms.joinByCode(session.getJoinCode(), "Alice");
    JoinedRoom bob = rooms.joinByCode(session.getJoinCode(), "Bob");

    rooms.submitInput(
        opened.roomId(),
        opened.hostToken(),
        UUID.randomUUID(),
        "start_round",
        json.valueToTree(Map.of("prompt", "Best snack?")));
    rooms.submitInput(
        opened.roomId(),
        alice.resumeToken(),
        UUID.randomUUID(),
        "submit",
        json.valueToTree(Map.of("text", "Pretzels")));
    RoomViewSnapshot votingView =
        rooms.submitInput(
            opened.roomId(),
            bob.resumeToken(),
            UUID.randomUUID(),
            "submit",
            json.valueToTree(Map.of("text", "Popcorn")));

    // Pick each player's eligible submission (not their own) from their voting views.
    String aliceTarget = firstVotableSubmissionId(rooms.view(opened.roomId(), alice.resumeToken()));
    String bobTarget = firstVotableSubmissionId(votingView);

    rooms.submitInput(
        opened.roomId(),
        alice.resumeToken(),
        UUID.randomUUID(),
        "vote",
        json.valueToTree(Map.of("submissionId", aliceTarget)));
    rooms.submitInput(
        opened.roomId(),
        bob.resumeToken(),
        UUID.randomUUID(),
        "vote",
        json.valueToTree(Map.of("submissionId", bobTarget)));

    await()
        .untilAsserted(() ->
            assertThat(captured.events())
                .anySatisfy(mapped -> {
                  assertThat(mapped.tenantId()).isEqualTo(TenantContext.DEFAULT_TENANT_ID);
                  assertThat(mapped.event().type()).isEqualTo(CloudEventTypes.ROOM_ROUND_REVEALED);
                  assertThat(mapped.event().data())
                      .containsEntry("roomId", opened.roomId().toString())
                      .containsEntry("sessionId", session.getId().toString())
                      .containsEntry("kind", "prompt");
                }));
  }

  private static String firstVotableSubmissionId(RoomViewSnapshot snapshot) {
    for (JsonNode entry : snapshot.view().get("submissions")) {
      if (!entry.get("isOwn").booleanValue()) {
        return entry.get("id").stringValue();
      }
    }
    throw new AssertionError("No votable submission found in " + snapshot.view());
  }

  @TestConfiguration
  static class EventCaptureConfiguration {
    @Bean
    CapturingListener capturingListener(CloudEventMapper mapper) {
      return new CapturingListener(mapper);
    }
  }

  static class CapturingListener {
    private final List<MappedCloudEvent> events = new CopyOnWriteArrayList<>();
    private final CloudEventMapper mapper;

    CapturingListener(CloudEventMapper mapper) {
      this.mapper = mapper;
    }

    void clear() {
      events.clear();
    }

    List<MappedCloudEvent> events() {
      return List.copyOf(events);
    }

    @ApplicationModuleListener
    void on(SessionCreated event) {
      events.add(mapper.from(event));
    }

    @ApplicationModuleListener
    void on(SessionClosed event) {
      events.add(mapper.from(event));
    }

    @ApplicationModuleListener
    void on(InteractionOpened event) {
      events.add(mapper.from(event));
    }

    @ApplicationModuleListener
    void on(InteractionClosed event) {
      events.add(mapper.from(event));
    }

    @ApplicationModuleListener
    void on(InteractionResultFinalized event) {
      events.add(mapper.from(event));
    }

    @ApplicationModuleListener
    void on(RoomRoundRevealed event) {
      events.add(mapper.from(event));
    }
  }
}
