# Architecture Decision Records

This directory records significant architecture decisions for Olly.
It's a history, not current-state documentation.

For more information on ADRs, read [this blog post by Michael Nygard](https://cognitect.com/blog/2011/11/15/documenting-architecture-decisions).

## Creating an ADR

1. Copy `template.md` to `NNNN-short-title.md` using the next number.
2. Set `Status: Proposed` and include it in the PR that implements the decision.
3. Flip it to `Accepted` before merge.
4. Never rewrite an accepted ADR.
   To change a decision, write a new ADR and mark the old one `Superseded by NNNN`.

## Index

| ADR | Title | Status |
|-----|-------|--------|
| [0001](0001-record-architecture-decisions.md) | Record architecture decisions | Accepted |
| [0002](0002-use-modular-monolith.md) | Use a Modular Monolith | Accepted |
| [0003](0003-declare-deployment-topology.md) | Declare deployment topology explicitly | Accepted |
| [0004](0004-use-postgres-and-h2-with-flyway.md) | Use PostgreSQL and H2 with Flyway migrations | Accepted |
| [0005](0005-scope-data-by-tenant.md) | Scope all data by tenant, starting with a built-in default tenant | Accepted |
| [0006](0006-open-session-kinds-closed-lifecycle.md) | Open session kinds, closed lifecycle categories | Accepted |
| [0007](0007-put-infrastructure-behind-ports.md) | Put infrastructure behind ports with two adapters each | Accepted |
| [0008](0008-use-event-log-in-and-pubsub-out.md) | Send input through an event log and output through pub/sub | Accepted |
| [0009](0009-model-aggregates-with-spring-data-jdbc.md) | Model aggregates with Spring Data JDBC | Accepted |
| [0010](0010-expose-rest-and-graphql-over-shared-services.md) | Expose REST and GraphQL from each module over shared services | Accepted |
| [0011](0011-gate-entry-points-by-role.md) | Gate entry points by deployment role | Accepted |
| [0012](0012-store-interactions-with-kind-owned-definitions.md) | Store interactions in one table with kind-owned definitions | Accepted |
| [0013](0013-compose-interaction-kinds-from-stages.md) | Compose interaction kinds from voting stages | Accepted |
| [0014](0014-close-interactions-at-an-instant.md) | Close interactions at an instant and finalize results after a grace period | Accepted |
| [0015](0015-isolate-rooms-behind-ports-and-game-spi.md) | Isolate rooms behind ports and a stateless game SPI | Accepted |
| [0016](0016-use-raw-websocket-for-rooms.md) | Use a raw WebSocket protocol for interactive rooms | Accepted |
| [0017](0017-authenticate-with-composable-methods-and-credential-scoped-tenants.md) | Authenticate with composable methods and credential-scoped tenants | Accepted |
| [0018](0018-deliver-cloudevents-over-signed-webhooks.md) | Deliver CloudEvents over signed, SSRF-protected webhooks | Accepted |
| [0019](0019-use-valkey-sharded-pubsub-and-redis-lua-state.md) | Use Valkey sharded pub/sub and Redis Lua scripts for cluster state | Accepted |
| [0020](0020-shard-votes-and-rooms-with-kafka-and-kafka-streams.md) | Shard votes and rooms with Kafka and Kafka Streams | Accepted |
