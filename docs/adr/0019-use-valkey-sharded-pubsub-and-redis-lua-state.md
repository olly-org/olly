# 0019. Use Valkey sharded pub/sub and Redis Lua scripts for cluster state

- Status: Accepted
- Date: 2026-12-23

## Context

Cluster mode splits Olly across stateless `api` and `gateway` instances and stateful `core` instances.
Gateways need low-latency fan-out of live tally snapshots, room update notifications and cross-node room command replies without broadcasting every message to every shard in a Redis/Valkey cluster.
`TallyView` and `RoomStateStore` must reject stale out-of-order writes atomically, `RoomStateStore` must query active room deadlines across instances, and single-use WebSocket tickets minted on an `api` node must be redeemable exactly once on a `gateway` node.
Standalone mode (`olly.pubsub.type=in-memory`) must remain free of Redis auto-configuration, background connections and health check failures.

## Decision

Olly uses Lettuce (`io.lettuce:lettuce-core`) directly behind a conditional `RedisClient` bean activated only when `olly.pubsub.type=redis`, keeping `redis` as the configuration name while supporting Valkey and Redis 7+ servers interchangeably.
`RedisPubSub` uses Redis 7+ / Valkey sharded pub/sub (`SPUBLISH`, `SSUBSCRIBE` and `SUNSUBSCRIBE`) with UTF-8 channel names and raw `byte[]` payloads, reference-counting local subscribers per channel and isolating listener failures.
`RedisTallyView` and `RedisRoomStateStore` execute atomic Lua compare-and-set scripts so snapshots with lower or equal sequence/version numbers never overwrite newer state, and `RedisRoomStateStore` indexes absolute room deadlines in a Redis sorted set (`ZSET`) for `findDueRooms`.
Single-use WebSocket tickets in cluster mode are stored in Redis with TTL and redeemed atomically via `GETDEL`.

## Consequences

- Positive: Sharded pub/sub keeps fan-out traffic scoped to the shard owning each channel in clustered Valkey/Redis deployments.
- Positive: Standalone deployments create zero Redis clients, I/O threads or health probes.
- Positive: Atomic Lua scripts and `GETDEL` prevent race conditions across concurrent `core`, `api` and `gateway` nodes without external locks.
- Negative: Requires Valkey or Redis 7.0+ for `SPUBLISH`/`SSUBSCRIBE` and `GETDEL` support.

## Alternatives considered

- **Spring Data Redis auto-configuration (`spring-boot-starter-data-redis`):** triggers default Redis connection and health auto-configuration in standalone mode and uses legacy `SUBSCRIBE` instead of sharded `SSUBSCRIBE` in `RedisMessageListenerContainer`.
- **Legacy `PUBLISH`/`SUBSCRIBE`:** broadcasts every message to every node in a Redis/Valkey cluster, limiting fan-out scalability.
- **Client-side read-modify-write for version checks:** introduces lost-update races under concurrent failover or delayed snapshots.
