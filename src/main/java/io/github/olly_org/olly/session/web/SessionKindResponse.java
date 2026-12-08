package io.github.olly_org.olly.session.web;

import io.github.olly_org.olly.session.SessionType;

record SessionKindResponse(String id, String displayName) {

  static SessionKindResponse from(SessionType type) {
    return new SessionKindResponse(type.kind().id(), type.displayName());
  }
}
