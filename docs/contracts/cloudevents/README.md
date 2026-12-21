# CloudEvents v1.0 Contracts

Olly publishes outbound integration events in [CNCF CloudEvents v1.0](https://github.com/cloudevents/spec/blob/v1.0.2/cloudevents/spec.md) JSON structured format (`application/cloudevents+json`).

## Envelope

Every event conforms to [envelope.schema.json](envelope.schema.json) with:

- `specversion`: `"1.0"`
- `id`: UUIDv7 event identifier
- `source`: `/tenants/{tenantId}`
- `type`: reverse-DNS event type below
- `time`: RFC 3339 UTC timestamp
- `datacontenttype`: `"application/json"`
- `subject`: resource path within the tenant (`sessions/{id}`, `interactions/{id}`, `rooms/{id}`)
- `data`: event-specific JSON payload matching its schema below

## Event Catalog

| Type | Subject | Schema |
|---|---|---|
| `io.github.olly.session.created.v1` | `sessions/{sessionId}` | [session.created.v1.schema.json](session.created.v1.schema.json) |
| `io.github.olly.session.closed.v1` | `sessions/{sessionId}` | [session.closed.v1.schema.json](session.closed.v1.schema.json) |
| `io.github.olly.interaction.opened.v1` | `interactions/{interactionId}` | [interaction.opened.v1.schema.json](interaction.opened.v1.schema.json) |
| `io.github.olly.interaction.closed.v1` | `interactions/{interactionId}` | [interaction.closed.v1.schema.json](interaction.closed.v1.schema.json) |
| `io.github.olly.interaction.result-finalized.v1` | `interactions/{interactionId}` | [interaction.result-finalized.v1.schema.json](interaction.result-finalized.v1.schema.json) |
| `io.github.olly.room.round-revealed.v1` | `rooms/{roomId}` | [room.round-revealed.v1.schema.json](room.round-revealed.v1.schema.json) |
