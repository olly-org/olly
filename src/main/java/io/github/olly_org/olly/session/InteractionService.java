package io.github.olly_org.olly.session;

import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.identity.TenantContext;
import java.time.Clock;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class InteractionService {
  static final int MAX_DEFINITION_LENGTH = 65_536;

  private final InteractionRepository interactions;
  private final InteractionTypes types;
  private final SessionService sessions;
  private final TenantContext tenants;
  private final JsonMapper json;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  InteractionService(
      InteractionRepository interactions,
      InteractionTypes types,
      SessionService sessions,
      TenantContext tenants,
      JsonMapper json,
      ApplicationEventPublisher events,
      Clock clock) {
    this.interactions = interactions;
    this.types = types;
    this.sessions = sessions;
    this.tenants = tenants;
    this.json = json;
    this.events = events;
    this.clock = clock;
  }

  public Interaction create(UUID sessionId, InteractionKind kind, JsonNode definition) {
    Session session = requireOpenSession(sessionId);
    String stored = json.writeValueAsString(types.require(kind).validate(definition));
    if (stored.length() > MAX_DEFINITION_LENGTH) {
      throw new InvalidInteractionDefinitionException(
          "The definition is longer than " + MAX_DEFINITION_LENGTH + " characters.");
    }
    return interactions.save(
        Interaction.draft(Ids.newId(), session.getTenantId(), sessionId, kind, stored));
  }

  public Optional<Interaction> find(UUID id) {
    return interactions.findByTenantIdAndId(tenants.currentTenantId(), id);
  }

  /** Returns the session's interactions, oldest first. */
  public List<Interaction> listForSession(UUID sessionId) {
    sessions.find(sessionId).orElseThrow(() -> new SessionNotFoundException(sessionId));
    return listForSessions(List.of(sessionId)).get(sessionId);
  }

  /** Returns each session's interactions, oldest first, with an empty list for none. */
  public Map<UUID, List<Interaction>> listForSessions(Collection<UUID> sessionIds) {
    Map<UUID, List<Interaction>> bySession =
        interactions
            .findByTenantIdAndSessionIdInOrderByCreatedAtAscIdAsc(
                tenants.currentTenantId(), sessionIds)
            .stream()
            .collect(Collectors.groupingBy(Interaction::getSessionId));
    Map<UUID, List<Interaction>> result = new LinkedHashMap<>();
    sessionIds.forEach(id -> result.put(id, bySession.getOrDefault(id, List.of())));
    return result;
  }

  /** Returns the interaction's definition with kind-specific redactions applied for its state. */
  public JsonNode publicDefinition(Interaction interaction) {
    JsonNode parsed = json.readTree(interaction.getDefinition());
    return types
        .find(interaction.getKind())
        .map(type -> type.publicDefinition(parsed, interaction.getState()))
        .orElse(parsed);
  }

  /** Returns the public definition as JSON text. */
  public String publicDefinitionJson(Interaction interaction) {
    return json.writeValueAsString(publicDefinition(interaction));
  }

  @Transactional
  public Interaction open(UUID id) {
    Interaction interaction = require(id);
    requireOpenSession(interaction.getSessionId());
    interaction.open(clock.instant());
    Interaction saved = interactions.save(interaction);
    InteractionType type = types.require(saved.getKind());
    JsonNode definition = json.readTree(saved.getDefinition());
    Set<String> choices = type.choices(definition);
    events.publishEvent(
        new InteractionOpened(
            saved.getId(),
            saved.getSessionId(),
            saved.getTenantId(),
            saved.getKind(),
            choices,
            saved.getOpenedAt(),
            type.correctChoice(definition).orElse(null)));
    return saved;
  }

  @Transactional
  public Interaction close(UUID id) {
    Interaction interaction = require(id);
    interaction.close(clock.instant());
    Interaction saved = interactions.save(interaction);
    events.publishEvent(
        new InteractionClosed(saved.getId(), saved.getTenantId(), saved.getClosedAt()));
    return saved;
  }

  private Interaction require(UUID id) {
    return find(id).orElseThrow(() -> new InteractionNotFoundException(id));
  }

  private Session requireOpenSession(UUID sessionId) {
    Session session =
        sessions.find(sessionId).orElseThrow(() -> new SessionNotFoundException(sessionId));
    if (session.getState() != Session.State.OPEN) {
      throw new InteractionStateException("Session " + sessionId + " is closed.");
    }
    return session;
  }
}
