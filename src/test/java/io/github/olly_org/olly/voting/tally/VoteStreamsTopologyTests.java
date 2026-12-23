package io.github.olly_org.olly.voting.tally;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.voting.ingest.Vote;
import io.github.olly_org.olly.voting.ingest.VoteJson;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.apache.kafka.streams.StreamsConfig;
import org.apache.kafka.streams.TestInputTopic;
import org.apache.kafka.streams.Topology;
import org.apache.kafka.streams.TopologyTestDriver;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class VoteStreamsTopologyTests {
  private static final String VOTES_TOPIC = "olly.votes";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  @Test
  void splitsAggregationIntoTwoStagesAcrossRepartitionTopic() {
    Topology topology = VoteStreamsTopology.build(VOTES_TOPIC, JSON, _ -> {});
    String description = topology.describe().toString();

    assertThat(description)
        .contains("Sub-topology: 0")
        .contains("Sub-topology: 1")
        .contains(VoteStreamsTopology.PARTIALS_REPARTITION + "-repartition");
  }

  @Test
  void deduplicatesVoteRetriesAndTracksLatestChoicePerParticipant() {
    List<TallySnapshot> emitted = new ArrayList<>();
    Topology topology = VoteStreamsTopology.build(VOTES_TOPIC, JSON, emitted::add);

    try (TopologyTestDriver driver = new TopologyTestDriver(topology, streamProps())) {
      TestInputTopic<String, byte[]> input =
          driver.createInputTopic(VOTES_TOPIC, new StringSerializer(), new ByteArraySerializer());

      UUID interaction = UUID.randomUUID();
      UUID alice = UUID.randomUUID();
      UUID bob = UUID.randomUUID();

      Vote aliceFirst = vote(UUID.randomUUID(), interaction, alice, "a");
      send(input, aliceFirst);
      // Exact voteId retry must be dropped.
      send(input, aliceFirst);
      send(input, vote(UUID.randomUUID(), interaction, bob, "a"));
      // Re-voting the same choice with a fresh voteId must not emit a spurious snapshot.
      send(input, vote(UUID.randomUUID(), interaction, alice, "a"));
      // Changing choices moves one count from old to new.
      send(input, vote(UUID.randomUUID(), interaction, alice, "b"));
      send(input, vote(UUID.randomUUID(), interaction, bob, "b"));

      assertThat(emitted)
          .containsExactly(
              new TallySnapshot(interaction, 1L, Map.of("a", 1L)),
              new TallySnapshot(interaction, 2L, Map.of("a", 2L)),
              new TallySnapshot(interaction, 3L, Map.of("a", 1L, "b", 1L)),
              new TallySnapshot(interaction, 4L, Map.of("a", 0L, "b", 2L)));
    }
  }

  @Test
  void isolatesCountsAndSequencesAcrossInteractions() {
    List<TallySnapshot> emitted = new ArrayList<>();
    Topology topology = VoteStreamsTopology.build(VOTES_TOPIC, JSON, emitted::add);

    try (TopologyTestDriver driver = new TopologyTestDriver(topology, streamProps())) {
      TestInputTopic<String, byte[]> input =
          driver.createInputTopic(VOTES_TOPIC, new StringSerializer(), new ByteArraySerializer());

      UUID first = UUID.randomUUID();
      UUID second = UUID.randomUUID();
      UUID voter = UUID.randomUUID();

      send(input, vote(UUID.randomUUID(), first, voter, "yes"));
      send(input, vote(UUID.randomUUID(), second, voter, "no"));
      send(input, vote(UUID.randomUUID(), first, UUID.randomUUID(), "yes"));

      assertThat(emitted)
          .containsExactly(
              new TallySnapshot(first, 1L, Map.of("yes", 1L)),
              new TallySnapshot(second, 1L, Map.of("no", 1L)),
              new TallySnapshot(first, 2L, Map.of("yes", 2L)));
    }
  }

  private static void send(TestInputTopic<String, byte[]> topic, Vote vote) {
    topic.pipeInput(vote.participantId().toString(), VoteJson.write(JSON, vote));
  }

  private static Vote vote(UUID voteId, UUID interactionId, UUID participantId, String choice) {
    return new Vote(
        voteId, interactionId, InteractionKind.POLL, participantId, choice, Instant.now());
  }

  private static Properties streamProps() {
    Properties props = new Properties();
    props.put(StreamsConfig.APPLICATION_ID_CONFIG, "test-vote-streams-" + UUID.randomUUID());
    props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, "dummy:9092");
    return props;
  }
}
