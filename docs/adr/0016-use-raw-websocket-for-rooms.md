# 0016. Use a raw WebSocket protocol for interactive rooms

- Status: Accepted
- Date: 2026-12-19

## Context

Broadcast tallies push the same snapshot to every viewer, which fits one-way SSE and GraphQL subscriptions.
Interactive rooms need bidirectional, low-latency messaging where every player receives a personalized view and sends game inputs.
Tokens must not appear in URL query strings, which get recorded in access logs and browser history.
Slow or stalled connections must never block delivery to other players, and connections must drain cleanly on server shutdown.

## Decision

The `room` module exposes a raw Spring WebSocket endpoint at `/ws/rooms/{roomId}` gated by `@ConditionalOnRole(GATEWAY)` and documented in `docs/contracts/asyncapi.yaml`.
Clients authenticate by sending a `hello` JSON frame carrying their host or resume token as the first message; connections carrying a `token` query parameter are rejected during setup.
Once authenticated, the handler subscribes to `PubSub` on `rooms/{roomId}` before reading the initial view, then projects viewer-specific snapshots on each newer `RoomUpdate`.
Each connection writes through a bounded outbound queue drained on a dedicated virtual thread.
If the queue overflows or the application stops, the gateway sends a `reconnect` hint frame (`slow_consumer` or `server_shutdown`) and closes the socket so the client can resume cleanly with its token.

## Consequences

- Positive: The wire protocol is small, explicit and easy to use from plain browser JavaScript without a client library.
- Positive: Private game state never enters pub/sub because each gateway projects per-viewer views after receiving lightweight update notifications.
- Positive: A slow client is isolated to its own bounded queue and virtual thread and cannot stall other connections.
- Positive: Graceful shutdown drains sockets immediately instead of waiting out the servlet shutdown timeout.
- Negative: Clients must implement a tiny reconnect loop that sends `hello` again on reconnect.

## Alternatives considered

- **STOMP over WebSocket:** adds broker semantics, destination headers and client library overhead that get in the way of custom game frames and per-viewer projections.
- **GraphQL subscriptions only:** works for server push, but still requires separate HTTP mutations for inputs and buffers up to 256 messages inside Spring GraphQL before our queue.
- **Authenticating with `?token=...` in the WebSocket URL:** leaks secrets into proxy logs, reverse-proxy metrics and browser history.
- **Unbounded outbound queues:** lets one stalled connection consume unbounded heap under active room updates.
