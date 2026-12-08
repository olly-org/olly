# 0010. Expose REST and GraphQL from each module over shared services

- Status: Accepted
- Date: 2026-12-08

## Context

Embedders and webhooks want a simple REST API, and interactive clients want flexible queries and later subscriptions.
Both APIs must behave the same, and business logic must exist once.

## Decision

Each module owns its API adapters in `web/` and `graphql/` sub-packages, and both call the module's application service.
GraphQL is schema-first, with one schema file per module in `src/main/resources/graphql`.
REST is code-first, and springdoc generates its OpenAPI description.
REST is versioned by path (`/api/v1`) using Spring's native API versioning, restricted to `/api/**` so `/graphql` and `/actuator` stay unversioned.
REST errors use RFC 9457 Problem Details; GraphQL reports the same failures as errors with the same messages.
Open value sets such as session kinds are strings in both APIs, and a discovery endpoint lists the available values.
Tests call both APIs over real HTTP and assert they return identical data.

## Consequences

- Positive: Business logic exists once, and drift between the two APIs fails a test.
- Positive: Clients can build their UI from the discovery endpoint.
- Negative: Every feature needs two adapters.

## Alternatives considered

- **REST only:** no flexible queries or subscriptions.
- **GraphQL only:** harder for webhooks and simple integrations.
- **A top-level `api` module:** it would depend on every other module.
- **Header or media-type versioning:** less visible and harder to use from a terminal.
- **Global path-segment versioning through `spring.mvc.apiversion.*`:** applies to every request, so `/graphql` fails without a version segment.
