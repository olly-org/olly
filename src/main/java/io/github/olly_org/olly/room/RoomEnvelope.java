package io.github.olly_org.olly.room;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Self-contained room state stored in {@code RoomSnapshot#state()}. Holds hashed host and
 * participant resume tokens, recent idempotency keys and the game's serialized state so any node
 * restoring a snapshot can verify reconnects and build views immediately.
 */
record RoomEnvelope(
    String hostTokenHash,
    Map<UUID, StoredParticipant> participants,
    List<UUID> recentInputIds,
    byte[] gameState) {

  static final int MAX_RECENT_INPUTS = 500;

  RoomEnvelope {
    participants = participants == null ? Map.of() : new LinkedHashMap<>(participants);
    recentInputIds = recentInputIds == null ? List.of() : List.copyOf(recentInputIds);
    gameState = gameState == null ? new byte[0] : gameState.clone();
  }

  static RoomEnvelope initial(String hostTokenHash, byte[] gameState) {
    return new RoomEnvelope(hostTokenHash, Map.of(), List.of(), gameState);
  }

  Viewer resolveActor(String tokenHash) {
    if (RoomTokens.matches(hostTokenHash, tokenHash)) {
      return Viewer.host();
    }
    for (StoredParticipant participant : participants.values()) {
      if (RoomTokens.matches(participant.resumeTokenHash(), tokenHash)) {
        return Viewer.player(participant.id());
      }
    }
    throw new InvalidRoomTokenException("Invalid room token.");
  }

  Optional<StoredParticipant> participant(UUID participantId) {
    return Optional.ofNullable(participants.get(participantId));
  }

  boolean hasProcessedInput(UUID inputId) {
    return recentInputIds.contains(inputId);
  }

  RoomEnvelope withParticipant(
      Participant participant, String resumeTokenHash, byte[] nextGameState) {
    Map<UUID, StoredParticipant> updated = new LinkedHashMap<>(participants);
    updated.put(
        participant.id(),
        new StoredParticipant(
            participant.id(), participant.displayName(), participant.joinedAt(), resumeTokenHash));
    return new RoomEnvelope(hostTokenHash, updated, recentInputIds, nextGameState);
  }

  RoomEnvelope withInput(UUID inputId, byte[] nextGameState) {
    List<UUID> updated = new ArrayList<>(recentInputIds);
    updated.add(inputId);
    if (updated.size() > MAX_RECENT_INPUTS) {
      updated = updated.subList(updated.size() - MAX_RECENT_INPUTS, updated.size());
    }
    return new RoomEnvelope(hostTokenHash, participants, updated, nextGameState);
  }

  RoomEnvelope withGameState(byte[] nextGameState) {
    return new RoomEnvelope(hostTokenHash, participants, recentInputIds, nextGameState);
  }

  record StoredParticipant(UUID id, String displayName, Instant joinedAt, String resumeTokenHash) {}
}
