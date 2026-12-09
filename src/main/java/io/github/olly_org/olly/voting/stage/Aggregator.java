package io.github.olly_org.olly.voting.stage;

/** Starts the running count of one interaction's votes. */
public interface Aggregator {
  Aggregate start();
}
