# 0020. Shard votes and rooms with Kafka and Kafka Streams

- Status: Accepted
- Date: 2026-12-23

## Context

Cluster mode separates stateless `api` nodes from horizontally scaled `core` nodes while preserving strict per-participant vote ordering and exclusive single-owner execution per room.
Multiple `api` nodes must be able to append votes and route room commands durably without knowing which `core` instance owns a given participant shard or room.
Standalone mode (`olly.event-log.type=in-memory`) must remain free of Kafka auto-configuration, broker connections and health probe failures.

## Decision

Olly uses the Apache Kafka client (`org.apache.kafka:kafka-clients`) and Kafka Streams (`org.apache.kafka:kafka-streams`) libraries directly behind conditional configuration activated only when `olly.event-log.type=kafka`, with topics lazily ensured via `KafkaTopics`.
`KafkaVoteLog` appends votes with `acks=all` and idempotent producers to `<prefix>.votes` keyed by `participantId`, preserving per-participant ordering across partitions so vote deduplication and vote changes remain deterministic.
`KafkaRoomRouter` routes room commands with `acks=all` and idempotent producers to `<prefix>.room-inputs` keyed by `roomId`, using a dedicated consumer group with `CooperativeStickyAssignor` so each partition is owned exclusively by one `core` instance and every room's commands run serially without cross-node locks.
Vote aggregation and interaction lifecycle synchronization in cluster mode build on the same Kafka cluster using a two-stage Kafka Streams topology (deduplicate and count per participant partition, then repartition by `interactionId` to merge partials) and a broadcast `<prefix>.interaction-events` topic.

## Consequences

- Positive: Adding or losing `core` instances rebalances room and vote partitions automatically via Kafka cooperative sticky assignment.
- Positive: Lazy producer and consumer initialization keeps `api` nodes producer-only and `gateway` nodes free of Kafka connections altogether.
- Positive: Standalone deployments incur zero Kafka client startup cost or Spring Kafka auto-configuration.
- Negative: Operators deploying cluster mode must provision a Kafka cluster (or KRaft broker) alongside PostgreSQL and Valkey/Redis.

## Alternatives considered

- **Spring for Apache Kafka (`spring-kafka`):** introduces `KafkaAutoConfiguration` and `KafkaAdmin` beans that interfere with standalone mode unless excluded, and adds abstraction layers over straightforward producer/consumer and Streams lifecycles.
- **Database-backed job queue for rooms and votes:** couples hot-path write throughput and ordering guarantees to PostgreSQL row locks instead of partitioned append-only logs.
- **Keying `<prefix>.votes` by `interactionId`:** creates hot partitions during large single-interaction broadcasts; keying by `participantId` spreads load evenly across every partition and feeds two-stage aggregation.
