package io.github.olly_org.olly.session.web;

import io.github.olly_org.olly.session.Session;
import java.time.Instant;
import java.util.UUID;

record SessionResponse(
    UUID id, String joinCode, String kind, Session.State state, Instant createdAt) {

  static SessionResponse from(Session session) {
    return new SessionResponse(
        session.getId(),
        session.getJoinCode(),
        session.getKind().id(),
        session.getState(),
        session.getCreatedAt());
  }
}
