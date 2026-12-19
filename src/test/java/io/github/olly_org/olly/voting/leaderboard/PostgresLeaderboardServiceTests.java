package io.github.olly_org.olly.voting.leaderboard;

import io.github.olly_org.olly.TestcontainersConfiguration;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
class PostgresLeaderboardServiceTests extends AbstractLeaderboardServiceTests {}
