package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
abstract class AbstractMigrationTests {

  private static final UUID DEFAULT_TENANT_ID =
      UUID.fromString("00000000-0000-0000-0000-000000000001");

  @Autowired Flyway flyway;

  @Autowired JdbcTemplate jdbc;

  @Test
  void appliesEveryMigration() {
    assertThat(flyway.info().pending()).isEmpty();
    assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("9");
  }

  @Test
  void insertsDefaultTenant() {
    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM tenants WHERE id = ? AND slug = 'default'",
            Integer.class,
            DEFAULT_TENANT_ID);
    assertThat(count).isEqualTo(1);
  }

  @Test
  @Transactional
  void rejectsDuplicateJoinCodeAmongOpenSessions() {
    insertSession("ABC234", "poll", "OPEN");

    assertThatThrownBy(() -> insertSession("ABC234", "poll", "OPEN"))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @Transactional
  void reusesJoinCodesOfClosedSessions() {
    insertSession("ABC234", "poll", "CLOSED");
    insertSession("ABC234", "poll", "CLOSED");
    insertSession("ABC234", "poll", "OPEN");

    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM sessions WHERE join_code = 'ABC234'", Integer.class);
    assertThat(count).isEqualTo(3);
  }

  @Test
  @Transactional
  void rejectsOpenSessionWithoutLiveJoinCode() {
    assertThatThrownBy(() -> insertSession("ABC234", null, "poll", "OPEN"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void rejectsClosedSessionHoldingLiveJoinCode() {
    assertThatThrownBy(() -> insertSession("ABC234", "ABC234", "poll", "CLOSED"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void acceptsPluginKindsWithoutMigration() {
    insertSession("BNG234", "acme.bingo", "OPEN");

    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM sessions WHERE kind = 'acme.bingo'", Integer.class);
    assertThat(count).isEqualTo(1);
  }

  @Test
  @Transactional
  void rejectsUnknownLifecycleState() {
    assertThatThrownBy(() -> insertSession("STA234", "poll", "PAUSED"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void acceptsPluginInteractionKindsWithoutMigration() {
    insertInteraction(insertSession("INT234", "poll", "OPEN"), "acme.bingo", "DRAFT");

    Integer count =
        jdbc.queryForObject(
            "SELECT count(*) FROM interactions WHERE kind = 'acme.bingo'", Integer.class);
    assertThat(count).isEqualTo(1);
  }

  @Test
  @Transactional
  void rejectsUnknownInteractionState() {
    UUID sessionId = insertSession("INT234", "poll", "OPEN");

    assertThatThrownBy(() -> insertInteraction(sessionId, "poll", "PAUSED"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void rejectsInteractionsOfUnknownSessions() {
    assertThatThrownBy(() -> insertInteraction(UUID.randomUUID(), "poll", "DRAFT"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void rejectsDuplicateLeaderboardEntryPerParticipantAndSession() {
    UUID sessionId = insertSession("LDB234", "quiz", "OPEN");
    UUID participantId = UUID.randomUUID();
    insertLeaderboardEntry(sessionId, participantId, 100);

    assertThatThrownBy(() -> insertLeaderboardEntry(sessionId, participantId, 200))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @Transactional
  void rejectsNegativeLeaderboardScore() {
    UUID sessionId = insertSession("LDN234", "quiz", "OPEN");

    assertThatThrownBy(() -> insertLeaderboardEntry(sessionId, UUID.randomUUID(), -1))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void rejectsLeaderboardEntryOfUnknownSession() {
    assertThatThrownBy(() -> insertLeaderboardEntry(UUID.randomUUID(), UUID.randomUUID(), 50))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void rejectsDuplicateApiKeyHash() {
    String hash = "a".repeat(64);
    insertApiKey(DEFAULT_TENANT_ID, hash);

    assertThatThrownBy(() -> insertApiKey(DEFAULT_TENANT_ID, hash))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  @Transactional
  void rejectsApiKeyOfUnknownTenant() {
    assertThatThrownBy(() -> insertApiKey(UUID.randomUUID(), "b".repeat(64)))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void rejectsWebhookOfUnknownTenant() {
    assertThatThrownBy(() -> insertWebhook(UUID.randomUUID(), 0))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void rejectsNegativeWebhookConsecutiveFailures() {
    assertThatThrownBy(() -> insertWebhook(DEFAULT_TENANT_ID, -1))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void rejectsInvalidWebhookDeliveryState() {
    UUID webhookId = insertWebhook(DEFAULT_TENANT_ID, 0);

    assertThatThrownBy(() -> insertWebhookDelivery(webhookId, "UNKNOWN"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  @Test
  @Transactional
  void rejectsWebhookDeliveryOfUnknownWebhook() {
    assertThatThrownBy(() -> insertWebhookDelivery(UUID.randomUUID(), "PENDING"))
        .isInstanceOf(DataIntegrityViolationException.class);
  }

  private UUID insertWebhook(UUID tenantId, int consecutiveFailures) {
    UUID id = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now();
    jdbc.update(
        """
        INSERT INTO webhooks
            (id, tenant_id, url, description, signing_secret, event_types, enabled,
             consecutive_failures, version, created_at, updated_at)
        VALUES (?, ?, 'https://93.184.216.34/hook', 'test', 'whsec_test', '["*"]', true, ?, 0, ?, ?)
        """,
        id,
        tenantId,
        consecutiveFailures,
        now,
        now);
    return id;
  }

  private void insertWebhookDelivery(UUID webhookId, String state) {
    OffsetDateTime now = OffsetDateTime.now();
    jdbc.update(
        """
        INSERT INTO webhook_deliveries
            (id, tenant_id, webhook_id, event_id, event_type, payload, state, attempts,
             next_attempt_at, version, created_at, updated_at)
        VALUES (?, ?, ?, 'evt-1', 'io.github.olly.session.created.v1', '{}', ?, 0, ?, 0, ?, ?)
        """,
        UUID.randomUUID(),
        DEFAULT_TENANT_ID,
        webhookId,
        state,
        now,
        now,
        now);
  }

  private void insertApiKey(UUID tenantId, String keyHash) {
    OffsetDateTime now = OffsetDateTime.now();
    jdbc.update(
        """
        INSERT INTO api_keys
            (id, tenant_id, name, key_prefix, key_hash, version, created_at, updated_at)
        VALUES (?, ?, 'ci', 'olly_live_01020304', ?, 0, ?, ?)
        """,
        UUID.randomUUID(),
        tenantId,
        keyHash,
        now,
        now);
  }

  private void insertLeaderboardEntry(UUID sessionId, UUID participantId, long score) {
    OffsetDateTime now = OffsetDateTime.now();
    jdbc.update(
        """
        INSERT INTO leaderboard_entries
            (id, tenant_id, session_id, participant_id, score, version, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, 0, ?, ?)
        """,
        UUID.randomUUID(),
        DEFAULT_TENANT_ID,
        sessionId,
        participantId,
        score,
        now,
        now);
  }

  private void insertInteraction(UUID sessionId, String kind, String state) {
    OffsetDateTime now = OffsetDateTime.now();
    jdbc.update(
        """
        INSERT INTO interactions
            (id, tenant_id, session_id, kind, definition, state, version, created_at, updated_at)
        VALUES (?, ?, ?, ?, '{}', ?, 0, ?, ?)
        """,
        UUID.randomUUID(),
        DEFAULT_TENANT_ID,
        sessionId,
        kind,
        state,
        now,
        now);
  }

  private UUID insertSession(String joinCode, String kind, String state) {
    return insertSession(joinCode, "OPEN".equals(state) ? joinCode : null, kind, state);
  }

  private UUID insertSession(String joinCode, String liveJoinCode, String kind, String state) {
    UUID id = UUID.randomUUID();
    OffsetDateTime now = OffsetDateTime.now();
    jdbc.update(
        """
        INSERT INTO sessions
            (id, tenant_id, join_code, live_join_code, kind, state, version, created_at, updated_at)
        VALUES (?, ?, ?, ?, ?, ?, 0, ?, ?)
        """,
        id,
        DEFAULT_TENANT_ID,
        joinCode,
        liveJoinCode,
        kind,
        state,
        now,
        now);
    return id;
  }
}
