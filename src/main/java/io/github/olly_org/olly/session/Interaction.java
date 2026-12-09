package io.github.olly_org.olly.session;

import java.time.Instant;
import java.util.UUID;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Version;
import org.springframework.data.relational.core.mapping.Table;

/** Something a session's audience responds to, such as a poll; its kind owns the definition. */
@Table("interactions")
public class Interaction {
  @Id private final UUID id;
  private final UUID tenantId;
  private final UUID sessionId;
  private final InteractionKind kind;

  /** JSON in the form its kind's {@link InteractionType#validate} returned. */
  private final String definition;

  private State state;
  @Version private Integer version;
  @CreatedDate private Instant createdAt;
  @LastModifiedDate private Instant updatedAt;
  private Instant openedAt;
  private Instant closedAt;

  @PersistenceCreator
  Interaction(
      UUID id,
      UUID tenantId,
      UUID sessionId,
      InteractionKind kind,
      String definition,
      State state,
      Integer version,
      Instant createdAt,
      Instant updatedAt,
      Instant openedAt,
      Instant closedAt) {
    this.id = id;
    this.tenantId = tenantId;
    this.sessionId = sessionId;
    this.kind = kind;
    this.definition = definition;
    this.state = state;
    this.version = version;
    this.createdAt = createdAt;
    this.updatedAt = updatedAt;
    this.openedAt = openedAt;
    this.closedAt = closedAt;
  }

  static Interaction draft(
      UUID id, UUID tenantId, UUID sessionId, InteractionKind kind, String definition) {
    return new Interaction(
        id, tenantId, sessionId, kind, definition, State.DRAFT, null, null, null, null, null);
  }

  void open(Instant now) {
    transitionTo(State.OPEN);
    openedAt = now;
  }

  void close(Instant now) {
    transitionTo(State.CLOSED);
    closedAt = now;
  }

  private void transitionTo(State next) {
    if (!state.canTransitionTo(next)) {
      throw new InteractionStateException(
          "Interaction " + id + " is " + state + " and can't become " + next + ".");
    }
    state = next;
  }

  public UUID getId() {
    return id;
  }

  public UUID getTenantId() {
    return tenantId;
  }

  public UUID getSessionId() {
    return sessionId;
  }

  public InteractionKind getKind() {
    return kind;
  }

  public String getDefinition() {
    return definition;
  }

  public State getState() {
    return state;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  public Instant getOpenedAt() {
    return openedAt;
  }

  public Instant getClosedAt() {
    return closedAt;
  }

  /** Lifecycle category shared by every kind; kinds keep finer phases of their own. */
  public enum State {
    DRAFT,
    OPEN,
    CLOSED;

    boolean canTransitionTo(State next) {
      return (this == DRAFT && next == OPEN) || (this == OPEN && next == CLOSED);
    }
  }
}
