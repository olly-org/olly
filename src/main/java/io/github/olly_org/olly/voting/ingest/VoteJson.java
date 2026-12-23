package io.github.olly_org.olly.voting.ingest;

import io.github.olly_org.olly.session.InteractionKind;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** Shared JSON wire format for {@link Vote} records stored in Kafka. */
public final class VoteJson {
  private VoteJson() {}

  public static byte[] write(JsonMapper json, Vote vote) {
    return json.writeValueAsBytes(VoteRecord.from(vote));
  }

  public static Vote read(JsonMapper json, byte[] payload) {
    return json.readValue(payload, VoteRecord.class).toVote();
  }

  private record VoteRecord(
      UUID voteId,
      UUID interactionId,
      String kind,
      UUID participantId,
      String choice,
      Instant receivedAt) {

    static VoteRecord from(Vote vote) {
      return new VoteRecord(
          vote.voteId(),
          vote.interactionId(),
          vote.kind().id(),
          vote.participantId(),
          vote.choice(),
          vote.receivedAt());
    }

    Vote toVote() {
      return new Vote(
          voteId, interactionId, new InteractionKind(kind), participantId, choice, receivedAt);
    }
  }
}
