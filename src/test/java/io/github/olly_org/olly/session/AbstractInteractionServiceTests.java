package io.github.olly_org.olly.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.identity.TenantContext;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@RecordApplicationEvents
abstract class AbstractInteractionServiceTests {

  @Autowired ApplicationEvents events;

  @Autowired InteractionService interactions;

  @Autowired SessionService sessions;

  @Autowired JsonMapper json;

  @Autowired JdbcTemplate jdbc;

  private JsonNode pollDefinition() {
    return json.readTree("{\"question\": \"Best colour?\", \"options\": [\"Red\", \"Blue\"]}");
  }

  private Interaction createPoll(UUID sessionId) {
    return interactions.create(sessionId, InteractionKind.POLL, pollDefinition());
  }

  @Test
  void createsADraftInTheSession() {
    Session session = sessions.create(SessionKind.POLL);

    Interaction interaction = createPoll(session.getId());

    assertThat(interaction.getState()).isEqualTo(Interaction.State.DRAFT);
    assertThat(interaction.getSessionId()).isEqualTo(session.getId());
    assertThat(interaction.getTenantId()).isEqualTo(TenantContext.DEFAULT_TENANT_ID);
    assertThat(interaction.getId().version()).isEqualTo(7);
    assertThat(interaction.getCreatedAt()).isNotNull().isEqualTo(interaction.getUpdatedAt());
  }

  @Test
  void storesThePlainKindAndTheValidatedDefinition() {
    Interaction interaction = createPoll(sessions.create(SessionKind.POLL).getId());

    var stored =
        jdbc.queryForMap(
            "SELECT kind, definition FROM interactions WHERE id = ?", interaction.getId());
    assertThat(stored.get("kind")).isEqualTo("poll");
    assertThat(json.readTree((String) stored.get("definition")))
        .isEqualTo(
            json.readTree(
                """
                {"question": "Best colour?",
                 "options": [{"id": "1", "label": "Red"}, {"id": "2", "label": "Blue"}]}
                """));
    assertThat(interactions.find(interaction.getId()))
        .hasValueSatisfying(
            found -> assertThat(found.getDefinition()).isEqualTo(interaction.getDefinition()));
  }

  @Test
  void listsASessionsInteractionsOldestFirst() {
    Session session = sessions.create(SessionKind.POLL);
    Session other = sessions.create(SessionKind.POLL);
    Interaction first = createPoll(session.getId());
    Interaction second = createPoll(session.getId());
    createPoll(other.getId());

    assertThat(interactions.listForSession(session.getId()))
        .extracting(Interaction::getId)
        .containsExactly(first.getId(), second.getId());
    assertThat(interactions.listForSessions(List.of(session.getId(), UUID.randomUUID())))
        .hasSize(2)
        .containsValue(List.of());
  }

  @Test
  void opensAndClosesOnce() {
    Interaction interaction = createPoll(sessions.create(SessionKind.POLL).getId());

    Interaction opened = interactions.open(interaction.getId());
    assertThat(opened.getState()).isEqualTo(Interaction.State.OPEN);
    assertThat(opened.getOpenedAt()).isNotNull();
    assertThatThrownBy(() -> interactions.open(interaction.getId()))
        .isInstanceOf(InteractionStateException.class);

    Interaction closed = interactions.close(interaction.getId());
    assertThat(closed.getState()).isEqualTo(Interaction.State.CLOSED);
    assertThat(closed.getClosedAt()).isNotNull();
    assertThatThrownBy(() -> interactions.close(interaction.getId()))
        .isInstanceOf(InteractionStateException.class);
  }

  @Test
  void publishesEventsWhenOpenedAndClosed() {
    Interaction interaction = createPoll(sessions.create(SessionKind.POLL).getId());

    Interaction opened = interactions.open(interaction.getId());
    Interaction closed = interactions.close(interaction.getId());

    assertThat(events.stream(InteractionOpened.class))
        .containsExactly(
            new InteractionOpened(
                interaction.getId(),
                interaction.getSessionId(),
                TenantContext.DEFAULT_TENANT_ID,
                InteractionKind.POLL,
                Set.of("1", "2"),
                opened.getOpenedAt(),
                null));
    assertThat(events.stream(InteractionClosed.class))
        .containsExactly(
            new InteractionClosed(
                interaction.getId(), TenantContext.DEFAULT_TENANT_ID, closed.getClosedAt()));
  }

  @Test
  void needsAnOpenSessionToCreateOrOpen() {
    Session session = sessions.create(SessionKind.POLL);
    Interaction draft = createPoll(session.getId());
    sessions.close(session.getId());

    assertThatThrownBy(() -> createPoll(session.getId()))
        .isInstanceOf(InteractionStateException.class);
    assertThatThrownBy(() -> interactions.open(draft.getId()))
        .isInstanceOf(InteractionStateException.class);
  }

  @Test
  void rejectsUnknownSessionsKindsAndInteractions() {
    UUID sessionId = sessions.create(SessionKind.POLL).getId();

    assertThatThrownBy(() -> createPoll(UUID.randomUUID()))
        .isInstanceOf(SessionNotFoundException.class);
    assertThatThrownBy(() -> interactions.listForSession(UUID.randomUUID()))
        .isInstanceOf(SessionNotFoundException.class);
    assertThatThrownBy(() ->
            interactions.create(sessionId, new InteractionKind("acme.bingo"), pollDefinition()))
        .isInstanceOf(UnknownInteractionKindException.class)
        .hasMessageContaining("Available: poll, quiz");
    assertThatThrownBy(() -> interactions.open(UUID.randomUUID()))
        .isInstanceOf(InteractionNotFoundException.class);
  }

  @Test
  void rejectsInvalidDefinitions() {
    UUID sessionId = sessions.create(SessionKind.POLL).getId();

    assertThatThrownBy(() ->
            interactions.create(
                sessionId, InteractionKind.POLL, json.readTree("{\"question\": \"q\"}")))
        .isInstanceOf(InvalidInteractionDefinitionException.class);
  }

  @Test
  void doesNotSeeAnotherTenantsInteractions() {
    UUID otherTenant = UUID.randomUUID();
    UUID otherSession = UUID.randomUUID();
    UUID otherInteraction = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now();
    jdbc.update(
        "INSERT INTO tenants (id, slug, name, created_at, updated_at) VALUES (?, ?, 'Other', ?, ?)",
        otherTenant,
        "other-" + otherTenant,
        now,
        now);
    jdbc.update(
        """
        INSERT INTO sessions
            (id, tenant_id, join_code, live_join_code, kind, state, version, created_at, updated_at)
        VALUES (?, ?, 'YYYYYY', 'YYYYYY', 'poll', 'OPEN', 0, ?, ?)
        """,
        otherSession,
        otherTenant,
        now,
        now);
    jdbc.update(
        """
        INSERT INTO interactions
            (id, tenant_id, session_id, kind, definition, state, version, created_at, updated_at)
        VALUES (?, ?, ?, 'poll', '{}', 'DRAFT', 0, ?, ?)
        """,
        otherInteraction,
        otherTenant,
        otherSession,
        now,
        now);

    assertThat(interactions.find(otherInteraction)).isEmpty();
    assertThat(interactions.listForSessions(List.of(otherSession)).get(otherSession)).isEmpty();
    assertThatThrownBy(() -> interactions.open(otherInteraction))
        .isInstanceOf(InteractionNotFoundException.class);
  }
}
