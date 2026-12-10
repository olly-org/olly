package io.github.olly_org.olly.voting.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionService;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.session.SessionService;
import io.github.olly_org.olly.voting.stage.Outcome;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
abstract class AbstractResultServiceTests {
  private static final Map<String, Long> COUNTS = Map.of("1", 3L, "2", 3L, "3", 0L);
  private static final Outcome TIE = new Outcome(List.of("1", "2"));

  @Autowired ResultService results;

  @Autowired SessionService sessions;

  @Autowired InteractionService interactions;

  @Autowired JsonMapper json;

  @Test
  void readsBackARecordedResult() {
    UUID id = createPoll();

    InteractionResult recorded = results.record(id, TenantContext.DEFAULT_TENANT_ID, COUNTS, TIE);

    assertThat(recorded.counts()).isEqualTo(COUNTS);
    assertThat(recorded.winners()).containsExactly("1", "2");
    assertThat(recorded.finalizedAt()).isNotNull();
    assertThat(results.find(id)).contains(recorded);
  }

  @Test
  void keepsOneResultPerInteraction() {
    UUID id = createPoll();
    results.record(id, TenantContext.DEFAULT_TENANT_ID, COUNTS, TIE);

    assertThatThrownBy(() ->
            results.record(id, TenantContext.DEFAULT_TENANT_ID, COUNTS, new Outcome(List.of())))
        .isInstanceOf(DuplicateKeyException.class);
  }

  @Test
  void hasNoResultUntilOneIsRecorded() {
    assertThat(results.find(createPoll())).isEmpty();
    assertThat(results.find(UUID.randomUUID())).isEmpty();
  }

  private UUID createPoll() {
    return interactions
        .create(
            sessions.create(SessionKind.POLL).getId(),
            InteractionKind.POLL,
            json.readTree("{\"question\": \"Tea or coffee?\", \"options\": [\"Tea\", \"Coffee\"]}"))
        .getId();
  }
}
