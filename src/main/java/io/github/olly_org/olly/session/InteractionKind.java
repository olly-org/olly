package io.github.olly_org.olly.session;

import java.util.regex.Pattern;

public record InteractionKind(String id) {
  private static final Pattern FORMAT = Pattern.compile("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)*");
  private static final int MAX_LENGTH = 64;

  public static final InteractionKind POLL = new InteractionKind("poll");
  public static final InteractionKind QUIZ = new InteractionKind("quiz");

  public InteractionKind {
    if (id == null || id.length() > MAX_LENGTH || !FORMAT.matcher(id).matches()) {
      throw new IllegalArgumentException("Invalid interaction kind: " + id);
    }
  }

  @Override
  public String toString() {
    return id;
  }
}
