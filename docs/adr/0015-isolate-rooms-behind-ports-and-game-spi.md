# 0015. Isolate rooms behind ports and a stateless game SPI

- Status: Accepted
- Date: 2026-12-19

## Context

Room-based games such as Jackbox-style prompt rounds differ fundamentally from broadcast voting.
Instead of a single high-fan-in counter, a deployment runs many small, independent state machines that need strong consistency: one authoritative owner per room.
Players in a room must see tailored views so hidden answers, drafts and authorship never leak to other participants.
In standalone mode, rooms must run in a single process with no external infrastructure; in cluster mode, rooms must shard across core instances and survive node failover without losing timer accuracy.

## Decision

We introduce a dedicated `room` module with two internal infrastructure ports and one public game SPI:

- `RoomRouter` delivers serialized commands to the single instance that owns a room, one at a time in order per room.
  Standalone mode uses `LocalRoomRouter` with striped per-room locks; cluster mode will map rooms onto Kafka partitions keyed by `roomId`, giving exclusive, fenced ownership via Kafka's consumer group protocol.
- `RoomStateStore` saves an immutable `RoomSnapshot` on every state transition, rejecting stale versions and indexing rooms by their next absolute `Instant` deadline.
  Storing absolute deadlines rather than remaining durations lets a new owner resume timers at the exact intended instant after failover.
  Standalone mode uses `InMemoryRoomStateStore`; cluster mode will use Valkey.
- `RoomGame<S>` is a stateless, deterministic SPI registered per `SessionKind` in `RoomGames`.
  Each transition (`initialState`, `onJoin`, `onInput`, `onTick`) takes the current state and server-authoritative `now` and returns a `RoomTransition<S>` carrying the next state, an optional absolute deadline and any points to award.
  `view(S, Viewer)` builds a viewer-specific JSON projection for either the host or one participant, preventing private state from leaving the server.

## Consequences

- Positive: Room games stay pure Java state machines that are fast and deterministic to test without databases or networks.
- Positive: Standalone and cluster adapters share abstract contract test suites (`RoomRouterContract` and `RoomStateStoreContract`).
- Positive: Storing absolute deadlines avoids timer drift during failover or process pauses.
- Neutral: Adding a new game kind requires implementing `RoomGame` and registering it as a Spring bean, matching `SessionType` and `InteractionType`.
- Negative: Serializing the entire room state on every transition adds overhead for very large states, so rooms should keep state compact.
- Negative: In-memory snapshots in standalone mode are lost if the process restarts while a room is active.

## Alternatives considered

- **Homegrown consistent-hash ring for room ownership:** requires cluster membership tracking and fencing tokens to prevent split-brain ownership during rebalances; Kafka partition assignment provides exclusive ownership without custom coordination.
- **Relative countdown timers in snapshots:** lose accuracy across restarts or failovers when time elapses between the snapshot and recovery.
- **Single broadcast room view filtered on the client:** leaks hidden answers and submission authors on the wire.
- **Storing room transitions directly in PostgreSQL:** adds database round-trips to every game tick and player action; only final scores and sessions belong in the relational store.
