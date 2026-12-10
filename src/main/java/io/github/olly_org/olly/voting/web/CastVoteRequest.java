package io.github.olly_org.olly.voting.web;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * A vote. The client generates {@code voteId} and reuses it when retrying. Until sign-in exists,
 * {@code participantId} is a UUID the client keeps between visits.
 */
record CastVoteRequest(@NotNull UUID voteId, @NotNull UUID participantId, @NotNull String choice) {}
