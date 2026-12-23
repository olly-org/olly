# olly
Olly (Open Live Interactions)

Status: Early development.

> [!NOTE]
> By default, `olly.auth.anonymous.enabled=true` lets anyone on your local network host sessions and vote in the built-in default tenant.
> For internet-facing or multi-tenant deployments, set `olly.auth.anonymous.enabled=false`, configure a persistent `olly.auth.participant-jwt.secret`, and authenticate callers with tenant API keys or external JWTs.

## Quick start

```sh
./gradlew bootRun
curl -i -X POST localhost:8080/api/v1/sessions -H 'Content-Type: application/json' -d '{"kind":"poll"}'
```

The REST API is documented at `/swagger-ui.html` and the GraphQL endpoint is `/graphql`.
Available session kinds are listed at `/api/v1/session-kinds` and by the `sessionKinds` GraphQL query.

## Run a live poll or quiz

1. Start Olly with `./gradlew bootRun`.
2. On your computer, open `http://<your-ip>:8080/host.html`, using its address on your network (on macOS, `ipconfig getifaddr en0`), so phones can reach the join link or scan the QR code.
3. Start a poll or quiz session and create a question.
4. On each phone, scan the QR code or open `http://<your-ip>:8080/play.html` and enter the join code.
5. Open voting, watch the bars move, then close voting to see the result and quiz leaderboard.

## Run a prompt room

1. Start Olly with `./gradlew bootRun`.
2. On your computer, open `http://<your-ip>:8080/room-host.html` and start a prompt room.
3. Have at least two friends scan the QR code or open `http://<your-ip>:8080/room-play.html`, enter the join code and choose a display name.
4. Start a round with a prompt. Players submit answers on their phones, vote on anonymized answers (never their own), and see the authors, winners and leaderboard revealed over WebSocket (`/ws/rooms/{roomId}`).
5. Reloading a phone reconnects automatically using the saved resume token.

## Authentication and multi-tenancy

Authentication methods are independently switchable under `olly.auth.*` and can be enabled side by side (see [ADR 0017](docs/adr/0017-authenticate-with-composable-methods-and-credential-scoped-tenants.md)):

- **API keys (`olly.auth.api-key.enabled=true`):** Manage per-tenant keys at `/api/v1/api-keys` (or GraphQL `createApiKey`/`revokeApiKey`). Keys carry an `olly_live_` prefix, are stored only as SHA-256 digests, and are accepted via `Authorization: Bearer <key>` or `X-Api-Key: <key>`.
- **Participant JWTs (`olly.auth.participant-jwt.enabled=true`):** Operators mint short-lived HS256 audience tokens at `POST /api/v1/auth/participant-token`. Participant JWTs can read sessions/results, vote as their own `participantId`, and join/play rooms, but cannot manage API keys, webhooks, or host mutations.
- **External JWTs (`olly.auth.external-jwt.enabled=false`):** Verify HS256 JWTs signed by an external identity provider matching `issuer` and resolving `tenant_id` (UUID or tenant slug) against existing tenants.
- **WebSocket tickets (`POST /api/v1/auth/ws-ticket`):** Exchange HTTP credentials for a short-lived single-use ticket (`wst_...`) sent in the room WebSocket's first `hello` frame (never the query string). Required for multi-tenant rooms and whenever `olly.auth.anonymous.enabled=false`; see [docs/contracts/asyncapi.yaml](docs/contracts/asyncapi.yaml).
- **Credential-scoped tenants:** Olly always derives the active tenant strictly from verified credentials and never trusts client-supplied `X-Tenant-Id` headers.

## Headless mode

Set `olly.ui.enabled=false` (`OLLY_UI_ENABLED=false`) to disable the built-in static host and participant pages (returning `404`) while keeping REST (`/api/v1/**`), GraphQL (`/graphql`), WebSockets (`/ws/rooms/{roomId}`), OpenAPI, and `/actuator/health` serving for embedded deployments.

## Webhooks and CloudEvents

Tenants can register outbound webhooks at `/api/v1/webhooks` (or GraphQL `createWebhook` / `updateWebhook` / `deleteWebhook`) and inspect delivery history at `/api/v1/webhooks/{id}/deliveries` (`webhookDeliveries`).

- Payloads follow [CNCF CloudEvents v1.0](docs/contracts/cloudevents/README.md) (`application/cloudevents+json`), with JSON Schemas published under `docs/contracts/cloudevents/`.
- Each delivery is signed with `X-Olly-Signature: t=<epoch>,v1=<hex-hmac-sha256>` over `<epoch>.<body>` using the webhook's `whsec_` signing secret (returned once at creation), along with `X-Olly-Timestamp` and `X-Olly-Webhook-Id`.
- SSRF protection enforces `https://` and globally routable IPv4/IPv6 addresses both on registration and immediately before connecting, with HTTP redirects disabled (`Redirect.NEVER`). Set `olly.integration.allow-private-webhook-urls=true` only in local development or tests.
- Failed deliveries retry with exponential backoff and trip a per-webhook circuit breaker after repeated failures without stalling other webhooks (see [ADR 0018](docs/adr/0018-deliver-cloudevents-over-signed-webhooks.md)).

## Configuration

With no configuration, Olly runs as a single standalone instance:
Every role runs in one process, pub/sub and the event log are in memory.

Set these as properties (`olly.*`) or as environment variables.

| Property | Environment variable | Default | Values |
|---|---|---|---|
| `olly.mode` | `OLLY_MODE` | `standalone` | `standalone`, `cluster` |
| `olly.node.roles` | `OLLY_NODE_ROLES` | `api,core,gateway` | any of `api`, `core`, `gateway` |
| `olly.pubsub.type` | `OLLY_PUBSUB_TYPE` | `in-memory` | `in-memory`, `redis` |
| `olly.pubsub.redis.uri` | `OLLY_PUBSUB_REDIS_URI` | `redis://localhost:6379` | Redis 7+ or Valkey connection URI when `olly.pubsub.type=redis` |
| `olly.pubsub.redis.key-prefix` | `OLLY_PUBSUB_REDIS_KEYPREFIX` | `olly` | prefix for Redis keys and sharded pub/sub channels |
| `olly.event-log.type` | `OLLY_EVENTLOG_TYPE` | `in-memory` | `in-memory`, `kafka` |
| `olly.event-log.kafka.bootstrap-servers` | `OLLY_EVENTLOG_KAFKA_BOOTSTRAPSERVERS` | `localhost:9092` | comma-separated Kafka broker addresses when `olly.event-log.type=kafka` |
| `olly.event-log.kafka.topic-prefix` | `OLLY_EVENTLOG_KAFKA_TOPICPREFIX` | `olly` | prefix for `<prefix>.votes`, `<prefix>.room-inputs` and `<prefix>.interaction-events` |
| `olly.event-log.kafka.consumer-group` | `OLLY_EVENTLOG_KAFKA_CONSUMERGROUP` | `olly-core` | base consumer group shared by `core` instances |
| `olly.event-log.kafka.partitions` | `OLLY_EVENTLOG_KAFKA_PARTITIONS` | `6` | default partition count when creating missing Olly topics |
| `olly.event-log.kafka.replication-factor` | `OLLY_EVENTLOG_KAFKA_REPLICATIONFACTOR` | `1` | replication factor when creating missing Olly topics |
| `olly.voting.close-grace` | `OLLY_VOTING_CLOSEGRACE` | `2s` | how long after a close to wait for votes still on their way |
| `olly.room.blocked-words` | `OLLY_ROOM_BLOCKEDWORDS` | *(empty)* | extra comma-separated words rejected by prompt room moderation |
| `olly.ui.enabled` | `OLLY_UI_ENABLED` | `true` | serve built-in static UI pages (`false` for headless API-only mode) |
| `olly.auth.anonymous.enabled` | `OLLY_AUTH_ANONYMOUS_ENABLED` | `true` | allow unauthenticated access in the default tenant |
| `olly.auth.api-key.enabled` | `OLLY_AUTH_APIKEY_ENABLED` | `true` | accept tenant API keys via `Authorization: Bearer` or `X-Api-Key` |
| `olly.auth.participant-jwt.enabled` | `OLLY_AUTH_PARTICIPANTJWT_ENABLED` | `true` | accept short-lived participant JWTs minted by Olly |
| `olly.auth.participant-jwt.secret` | `OLLY_AUTH_PARTICIPANTJWT_SECRET` | *(ephemeral)* | HS256 signing secret (>= 32 chars) for participant JWTs |
| `olly.auth.participant-jwt.ttl` | `OLLY_AUTH_PARTICIPANTJWT_TTL` | `2h` | lifetime of minted participant JWTs |
| `olly.auth.external-jwt.enabled` | `OLLY_AUTH_EXTERNALJWT_ENABLED` | `false` | accept externally signed HS256 JWTs |
| `olly.auth.external-jwt.issuer` | `OLLY_AUTH_EXTERNALJWT_ISSUER` | *(empty)* | required `iss` claim when external JWT auth is enabled |
| `olly.auth.external-jwt.hmac-secret` | `OLLY_AUTH_EXTERNALJWT_HMACSECRET` | *(empty)* | HS256 verification secret (>= 32 chars) for external JWTs |
| `olly.auth.external-jwt.tenant-claim` | `OLLY_AUTH_EXTERNALJWT_TENANTCLAIM` | `tenant_id` | JWT claim holding the target tenant UUID or slug |
| `olly.auth.ws-ticket.ttl` | `OLLY_AUTH_WSTICKET_TTL` | `30s` | lifetime of single-use WebSocket tickets |
| `olly.auth.allowed-origins` | `OLLY_AUTH_ALLOWEDORIGINS` | *(empty)* | comma-separated allowed CORS and WebSocket origins |
| `olly.integration.allow-private-webhook-urls` | `OLLY_INTEGRATION_ALLOWPRIVATEWEBHOOKURLS` | `false` | allow `http://` and private/loopback webhook URLs (dev/tests only) |
| `olly.integration.retry-base-delay` | `OLLY_INTEGRATION_RETRYBASEDELAY` | `1s` | base exponential backoff delay for failed webhook retries |
| `olly.integration.max-delivery-attempts` | `OLLY_INTEGRATION_MAXDELIVERYATTEMPTS` | `5` | maximum delivery attempts before marking a delivery `FAILED` |
| `olly.integration.circuit-failure-threshold` | `OLLY_INTEGRATION_CIRCUITFAILURETHRESHOLD` | `5` | consecutive failures before opening a webhook's circuit breaker |
| `olly.integration.circuit-cooldown` | `OLLY_INTEGRATION_CIRCUITCOOLDOWN` | `5m` | how long an open webhook circuit breaker skips delivery attempts |

### Modes

- **standalone**: one instance runs every role.
  Use this for local development and small self-hosted setups.
  In-memory pub/sub and event log are allowed.
- **cluster**: roles are split across instances (`api`, `core`, `gateway`).
  Pub/sub must be `redis` (Valkey or Redis 7+) and the event log must be `kafka` (Apache Kafka), sharing a PostgreSQL database (see [ADR 0019](docs/adr/0019-use-valkey-sharded-pubsub-and-redis-lua-state.md) and [ADR 0020](docs/adr/0020-shard-votes-and-rooms-with-kafka-and-kafka-streams.md)).

Olly refuses to start if the settings don't fit together.
For example, a standalone instance without all three roles, or a cluster using in-memory pub/sub, fails at startup with a message naming the property to fix.

### Running in cluster mode

Point all nodes at the same PostgreSQL database, Valkey/Redis 7+ server, Apache Kafka cluster, and persistent `OLLY_AUTH_PARTICIPANTJWT_SECRET`, then start each role independently:

```sh
# Common environment for every node
export OLLY_MODE=cluster
export OLLY_PUBSUB_TYPE=redis
export OLLY_PUBSUB_REDIS_URI=redis://valkey:6379
export OLLY_EVENTLOG_TYPE=kafka
export OLLY_EVENTLOG_KAFKA_BOOTSTRAPSERVERS=kafka:9092
export SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/olly
export SPRING_DATASOURCE_USERNAME=olly
export SPRING_DATASOURCE_PASSWORD=olly
export OLLY_AUTH_PARTICIPANTJWT_SECRET="replace-with-a-32-char-or-longer-secret"

# Start stateful core processors (scale horizontally across Kafka partitions)
OLLY_NODE_ROLES=core SERVER_PORT=8081 java -jar olly.jar

# Start stateless HTTP API nodes (REST + GraphQL queries/mutations)
OLLY_NODE_ROLES=api SERVER_PORT=8080 java -jar olly.jar

# Start stateless gateway nodes (SSE, GraphQL subscriptions, raw room WebSockets)
OLLY_NODE_ROLES=gateway SERVER_PORT=8082 java -jar olly.jar
```

When `olly.pubsub.type=redis` or `olly.event-log.type=kafka` is enabled, `/actuator/health` automatically registers `redis` and `kafka` health indicators (omitted in standalone mode so local setups start no Redis or Kafka clients).

### Roles

| Role | Responsibility |
|---|---|
| `api` | Handles HTTP requests (REST and GraphQL). |
| `gateway` | Holds client WebSocket connections and fans out live updates. |
| `core` | Runs game logic, owns room state, and processes each room's events in order. |

### Data

A standalone instance keeps its data in an H2 database file at `./data/olly`, relative to where it's started, so sessions and results survive a restart.
H2 is for trying Olly out.
For real use, point it at PostgreSQL with `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD`.

In standalone mode, votes and active room snapshots are held in memory; an interaction open during a restart loses its votes, while scores already awarded to a session's leaderboard survive restarts.
In cluster mode, votes flow through Kafka (`<prefix>.votes`) and are aggregated across partitions with Kafka Streams into Valkey/Redis (`RedisTallyView`), active room snapshots and absolute deadlines are persisted in Valkey/Redis (`RedisRoomStateStore`) so rooms survive `core` failover, and single-use WebSocket tickets minted on `api` nodes are redeemed atomically on `gateway` nodes via `GETDEL`.

### Metrics

Counters, timers and gauges are available at `/actuator/metrics` (requires operator authentication when anonymous access is disabled):

| Metric | Measures |
|---|---|
| `olly.auth.requests` | HTTP authentication decisions, tagged `method` and `outcome` (`authenticated`, `rejected`) |
| `olly.votes.accepted` | votes appended to the vote log |
| `olly.votes.rejected` | votes refused, tagged `reason` `not_open` or `invalid` |
| `olly.tally.snapshots` | tally snapshots published |
| `olly.rooms.opened` | rooms opened by core |
| `olly.rooms.transitions` | room state transitions persisted, tagged `type` (`open`, `join`, `input`, `tick`) |
| `olly.rooms.inputs.rejected` | room inputs refused, tagged `reason` (`invalid`, `unauthorized`, `not_found`) |
| `olly.rooms.ws.connections` | currently open room WebSocket connections |
| `olly.rooms.ws.disconnected` | room WebSockets closed by the gateway, tagged `reason` |
| `olly.webhooks.deliveries` | webhook delivery outcomes, tagged `outcome` (`delivered`, `retried`, `failed`, `circuit_open`, `blocked`) |
| `olly.webhooks.delivery.duration` | outbound webhook HTTP request latency |

At startup, Olly logs one line naming its mode, roles, enabled auth methods, UI mode, adapters and database.
