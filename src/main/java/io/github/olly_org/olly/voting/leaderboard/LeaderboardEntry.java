package io.github.olly_org.olly.voting.leaderboard;

import java.util.UUID;

/** One participant's standing on a session's leaderboard. */
public record LeaderboardEntry(UUID participantId, long score, int rank) {}
