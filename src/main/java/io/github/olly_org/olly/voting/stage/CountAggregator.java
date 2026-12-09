package io.github.olly_org.olly.voting.stage;

import io.github.olly_org.olly.voting.ingest.Vote;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/** Counts each participant's latest vote once, so a changed vote moves one count. */
final class CountAggregator implements Aggregator {
  @Override
  public Aggregate start() {
    return new Counts();
  }

  private static final class Counts implements Aggregate {
    private final Map<String, LongAdder> byValue = new ConcurrentHashMap<>();
    private final Map<UUID, Vote> latest = new ConcurrentHashMap<>();

    @Override
    public boolean apply(Vote vote) {
      boolean[] changed = {false};
      latest.compute(
          vote.participantId(),
          (participant, previous) -> {
            if (previous == null || !previous.choice().equals(vote.choice())) {
              adder(vote.choice()).increment();
              if (previous != null) {
                adder(previous.choice()).decrement();
              }
              changed[0] = true;
            }
            return vote;
          });
      return changed[0];
    }

    @Override
    public Map<String, Long> counts() {
      Map<String, Long> counts = new HashMap<>();
      byValue.forEach((value, adder) -> counts.put(value, adder.sum()));
      return counts;
    }

    @Override
    public Map<UUID, Vote> votes() {
      return Map.copyOf(latest);
    }

    private LongAdder adder(String value) {
      return byValue.computeIfAbsent(value, _ -> new LongAdder());
    }
  }
}
