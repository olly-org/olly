package io.github.olly_org.olly.voting.result;

import io.github.olly_org.olly.identity.TenantContext;
import io.github.olly_org.olly.voting.stage.Outcome;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** Saves and reads final results. */
@Service
public class ResultService {
  private static final TypeReference<Map<String, Long>> COUNTS = new TypeReference<>() {};
  private static final TypeReference<List<String>> WINNERS = new TypeReference<>() {};

  private final StoredResultRepository results;
  private final TenantContext tenants;
  private final JsonMapper json;

  ResultService(StoredResultRepository results, TenantContext tenants, JsonMapper json) {
    this.results = results;
    this.tenants = tenants;
    this.json = json;
  }

  /** Saves an interaction's final result. Each interaction has at most one. */
  public InteractionResult record(
      UUID interactionId, UUID tenantId, Map<String, Long> counts, Outcome outcome) {
    return toResult(
        results.save(
            StoredResult.of(
                interactionId,
                tenantId,
                json.writeValueAsString(counts),
                json.writeValueAsString(outcome.winners()))));
  }

  /**
   * Returns the final result of the current tenant's interaction, or empty if it isn't found or its
   * result isn't final yet.
   */
  public Optional<InteractionResult> find(UUID interactionId) {
    return results
        .findByTenantIdAndInteractionId(tenants.currentTenantId(), interactionId)
        .map(this::toResult);
  }

  private InteractionResult toResult(StoredResult stored) {
    return new InteractionResult(
        stored.getInteractionId(),
        json.readValue(stored.getCounts(), COUNTS),
        json.readValue(stored.getWinners(), WINNERS),
        stored.getCreatedAt());
  }
}
