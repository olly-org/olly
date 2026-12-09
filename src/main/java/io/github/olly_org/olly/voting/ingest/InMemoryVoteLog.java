package io.github.olly_org.olly.voting.ingest;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class InMemoryVoteLog implements VoteLog {
  private static final Logger log = LoggerFactory.getLogger(InMemoryVoteLog.class);

  private final Set<Consumer<Vote>> consumers = new CopyOnWriteArraySet<>();

  @Override
  public void append(Vote vote) {
    for (Consumer<Vote> consumer : consumers) {
      try {
        consumer.accept(vote);
      } catch (RuntimeException e) {
        log.warn("Consumer of vote {} failed", vote.voteId(), e);
      }
    }
  }

  @Override
  public Subscription subscribe(Consumer<Vote> consumer) {
    consumers.add(consumer);
    return () -> consumers.remove(consumer);
  }
}
