package io.github.olly_org.olly.voting.ingest;

import io.github.olly_org.olly.session.InteractionKind;
import java.time.Instant;
import java.util.UUID;

/** An accepted vote. It names its interaction's kind, so consumers can pick the kind's stages. */
public record Vote(
    UUID voteId,
    UUID interactionId,
    InteractionKind kind,
    UUID participantId,
    String choice,
    Instant receivedAt) {}
