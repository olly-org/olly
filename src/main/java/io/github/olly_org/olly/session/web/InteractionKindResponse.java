package io.github.olly_org.olly.session.web;

import io.github.olly_org.olly.session.InteractionType;

record InteractionKindResponse(String id, String displayName) {

  static InteractionKindResponse from(InteractionType type) {
    return new InteractionKindResponse(type.kind().id(), type.displayName());
  }
}
