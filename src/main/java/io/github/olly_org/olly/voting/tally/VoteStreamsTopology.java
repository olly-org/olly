package io.github.olly_org.olly.voting.tally;

import io.github.olly_org.olly.voting.ingest.Vote;
import io.github.olly_org.olly.voting.ingest.VoteJson;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.StreamsBuilder;
import org.apache.kafka.streams.Topology;
import org.apache.kafka.streams.kstream.Consumed;
import org.apache.kafka.streams.kstream.KStream;
import org.apache.kafka.streams.kstream.Repartitioned;
import org.apache.kafka.streams.processor.api.Processor;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.processor.api.RecordMetadata;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.state.Stores;
import tools.jackson.databind.json.JsonMapper;

/**
 * Two-stage Kafka Streams topology for horizontally scaled vote counting:
 *
 * <ol>
 *   <li>Stage 1 consumes {@code <prefix>.votes} keyed by {@code participantId}, deduplicates
 *       retried {@code voteId}s, tracks each participant's latest choice per interaction, and
 *       maintains per-partition partial choice counts.
 *   <li>Stage 2 repartitions partial counts by {@code interactionId}, merges every partition's
 *       latest partial counts idempotently, assigns a monotonic state-backed sequence number, and
 *       emits {@link TallySnapshot} updates.
 * </ol>
 */
final class VoteStreamsTopology {
  static final String SEEN_VOTES_STORE = "seen-votes";
  static final String PARTICIPANT_VOTES_STORE = "participant-votes";
  static final String PARTITION_PARTIALS_STORE = "partition-partials";
  static final String INTERACTION_PARTIALS_STORE = "interaction-partials";
  static final String PARTIALS_REPARTITION = "vote-partials";

  private VoteStreamsTopology() {}

  static Topology build(
      String votesTopic, JsonMapper json, Consumer<TallySnapshot> snapshotConsumer) {
    StreamsBuilder builder = new StreamsBuilder();
    builder.addStateStore(
        Stores.keyValueStoreBuilder(
            Stores.inMemoryKeyValueStore(SEEN_VOTES_STORE), Serdes.String(), Serdes.String()));
    builder.addStateStore(
        Stores.keyValueStoreBuilder(
            Stores.inMemoryKeyValueStore(PARTICIPANT_VOTES_STORE),
            Serdes.String(),
            Serdes.String()));
    builder.addStateStore(
        Stores.keyValueStoreBuilder(
            Stores.inMemoryKeyValueStore(PARTITION_PARTIALS_STORE),
            Serdes.String(),
            Serdes.ByteArray()));
    builder.addStateStore(
        Stores.keyValueStoreBuilder(
            Stores.inMemoryKeyValueStore(INTERACTION_PARTIALS_STORE),
            Serdes.String(),
            Serdes.ByteArray()));

    KStream<String, byte[]> votes =
        builder.stream(votesTopic, Consumed.with(Serdes.String(), Serdes.ByteArray()));

    KStream<String, byte[]> partials =
        votes.process(
            () -> new ParticipantVoteProcessor(json),
            SEEN_VOTES_STORE,
            PARTICIPANT_VOTES_STORE,
            PARTITION_PARTIALS_STORE);

    KStream<String, byte[]> byInteraction =
        partials.repartition(
            Repartitioned.with(Serdes.String(), Serdes.ByteArray()).withName(PARTIALS_REPARTITION));

    byInteraction
        .process(() -> new InteractionMergeProcessor(json), INTERACTION_PARTIALS_STORE)
        .foreach((_, bytes) -> snapshotConsumer.accept(json.readValue(bytes, TallySnapshot.class)));

    return builder.build();
  }

  private static final class ParticipantVoteProcessor
      implements Processor<String, byte[], String, byte[]> {
    private final JsonMapper json;
    private ProcessorContext<String, byte[]> context;
    private KeyValueStore<String, String> seenVotes;
    private KeyValueStore<String, String> participantVotes;
    private KeyValueStore<String, byte[]> partitionPartials;

    ParticipantVoteProcessor(JsonMapper json) {
      this.json = json;
    }

    @Override
    public void init(ProcessorContext<String, byte[]> context) {
      this.context = context;
      this.seenVotes = context.getStateStore(SEEN_VOTES_STORE);
      this.participantVotes = context.getStateStore(PARTICIPANT_VOTES_STORE);
      this.partitionPartials = context.getStateStore(PARTITION_PARTIALS_STORE);
    }

    @Override
    public void process(Record<String, byte[]> record) {
      if (record.value() == null) {
        return;
      }
      Vote vote = VoteJson.read(json, record.value());
      String voteId = vote.voteId().toString();
      if (seenVotes.get(voteId) != null) {
        return;
      }
      seenVotes.put(voteId, "1");

      String interactionKey = vote.interactionId().toString();
      String participantKey = interactionKey + ":" + vote.participantId();
      String previousChoice = participantVotes.get(participantKey);
      if (vote.choice().equals(previousChoice)) {
        return;
      }
      participantVotes.put(participantKey, vote.choice());

      byte[] existingBytes = partitionPartials.get(interactionKey);
      Map<String, Long> counts =
          existingBytes == null
              ? new HashMap<>()
              : new HashMap<>(json.readValue(existingBytes, CountsPayload.class).counts());

      counts.merge(vote.choice(), 1L, Long::sum);
      if (previousChoice != null) {
        counts.compute(
            previousChoice, (_, current) -> Math.max(0L, (current == null ? 0L : current) - 1L));
      }

      partitionPartials.put(interactionKey, json.writeValueAsBytes(new CountsPayload(counts)));

      int partition =
          context
              .recordMetadata()
              .map(RecordMetadata::partition)
              .orElseGet(() -> context.taskId().partition());
      byte[] partialBytes = json.writeValueAsBytes(new PartitionPartial(partition, counts));
      context.forward(record.withKey(interactionKey).withValue(partialBytes));
    }
  }

  private static final class InteractionMergeProcessor
      implements Processor<String, byte[], String, byte[]> {
    private final JsonMapper json;
    private ProcessorContext<String, byte[]> context;
    private KeyValueStore<String, byte[]> interactionPartials;

    InteractionMergeProcessor(JsonMapper json) {
      this.json = json;
    }

    @Override
    public void init(ProcessorContext<String, byte[]> context) {
      this.context = context;
      this.interactionPartials = context.getStateStore(INTERACTION_PARTIALS_STORE);
    }

    @Override
    public void process(Record<String, byte[]> record) {
      if (record.key() == null || record.value() == null) {
        return;
      }
      String interactionKey = record.key();
      PartitionPartial incoming = json.readValue(record.value(), PartitionPartial.class);

      byte[] existingBytes = interactionPartials.get(interactionKey);
      InteractionState existing =
          existingBytes == null
              ? new InteractionState(0L, Map.of())
              : json.readValue(existingBytes, InteractionState.class);

      Map<String, Map<String, Long>> byPartition = new HashMap<>(existing.byPartition());
      byPartition.put(Integer.toString(incoming.partition()), Map.copyOf(incoming.counts()));

      Map<String, Long> merged = new HashMap<>();
      for (Map<String, Long> partitionCounts : byPartition.values()) {
        for (Map.Entry<String, Long> entry : partitionCounts.entrySet()) {
          merged.merge(entry.getKey(), entry.getValue(), Long::sum);
        }
      }

      long nextSeq = existing.seq() + 1L;
      interactionPartials.put(
          interactionKey, json.writeValueAsBytes(new InteractionState(nextSeq, byPartition)));

      TallySnapshot snapshot = new TallySnapshot(UUID.fromString(interactionKey), nextSeq, merged);
      context.forward(record.withValue(json.writeValueAsBytes(snapshot)));
    }
  }

  private record CountsPayload(Map<String, Long> counts) {}

  private record PartitionPartial(int partition, Map<String, Long> counts) {}

  private record InteractionState(long seq, Map<String, Map<String, Long>> byPartition) {}
}
