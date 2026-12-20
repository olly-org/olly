# olly
Olly (Open Live Interactions)

Status: Early development, not usable yet.

> [!WARNING]
> Olly has no sign-in yet: anyone who can reach it can host sessions and vote.
> Run it only on a network you trust, and don't expose it to the internet.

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

## Configuration

With no configuration, Olly runs as a single standalone instance:
Every role runs in one process, pub/sub and the event log are in memory.

Set these as properties (`olly.*`) or as environment variables.

| Property | Environment variable | Default | Values |
|---|---|---|---|
| `olly.mode` | `OLLY_MODE` | `standalone` | `standalone`, `cluster` |
| `olly.node.roles` | `OLLY_NODE_ROLES` | `api,core,gateway` | any of `api`, `core`, `gateway` |
| `olly.pubsub.type` | `OLLY_PUBSUB_TYPE` | `in-memory` | `in-memory`, `redis` |
| `olly.event-log.type` | `OLLY_EVENTLOG_TYPE` | `in-memory` | `in-memory`, `kafka` |
| `olly.voting.close-grace` | `OLLY_VOTING_CLOSEGRACE` | `2s` | how long after a close to wait for votes still on their way |
| `olly.room.blocked-words` | `OLLY_ROOM_BLOCKEDWORDS` | *(empty)* | extra comma-separated words rejected by prompt room moderation |


### Modes

- **standalone**: one instance runs every role.
  Use this for local development and small self-hosted setups.
  In-memory pub/sub and event log are allowed.
- **cluster**: roles are split across instances.
  Pub/sub must be `redis` and the event log must be `kafka`.

Olly refuses to start if the settings don't fit together.
For example, a standalone instance without all three roles, or a cluster using in-memory pub/sub, fails at startup with a message naming the property to fix.

Cluster mode is not available yet.
The Redis and Kafka backends are planned for a later release.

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

Votes are held in memory until an interaction closes. An interaction that is open during a restart loses its votes, takes no new ones and gets no result: close it and create a new one.
Active room snapshots are also held in memory in standalone mode; scores already awarded to a session's leaderboard survive restarts.

### Metrics

Counters and gauges are available at `/actuator/metrics`:

| Metric | Measures |
|---|---|
| `olly.votes.accepted` | votes appended to the vote log |
| `olly.votes.rejected` | votes refused, tagged `reason` `not_open` or `invalid` |
| `olly.tally.snapshots` | tally snapshots published |
| `olly.rooms.opened` | rooms opened by core |
| `olly.rooms.transitions` | room state transitions persisted, tagged `type` (`open`, `join`, `input`, `tick`) |
| `olly.rooms.inputs.rejected` | room inputs refused, tagged `reason` (`invalid`, `unauthorized`, `not_found`) |
| `olly.rooms.ws.connections` | currently open room WebSocket connections |
| `olly.rooms.ws.disconnected` | room WebSockets closed by the gateway, tagged `reason` |

At startup, Olly logs one line naming its mode, roles, adapters and database.
