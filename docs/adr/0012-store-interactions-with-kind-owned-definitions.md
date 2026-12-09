# 0012. Store interactions in one table with kind-owned definitions

- Status: Accepted
- Date: 2026-12-08

## Context

A session's audience responds to interactions: polls now, and later quiz questions, word clouds, ratings, Jackbox-style prompts and plugin kinds.
Every kind shares an owner, a tenant and a lifecycle, but each has its own settings, such as a poll's options or a quiz question's correct answer.
ADR 0006 makes kinds an open set, and kinds composed from pipeline stages should need configuration only, so adding a kind must not need a migration.

## Decision

One `interactions` table holds what every kind shares: identifiers, tenant, session, kind, lifecycle state and timestamps.
Each kind's settings are stored as JSON in a `definition` column (the Serialized LOB pattern).
Each kind is an `InteractionType` in a registry, which validates a client's definition strictly and returns the form to store, such as a poll's numbered options.
The database never reads inside a definition.
`kind` is open, like session kinds; `state` is a platform-owned category (`DRAFT`, `OPEN`, `CLOSED`) with a `CHECK` constraint, and finer phases belong to each kind.
`definition` is `VARCHAR(65536)` rather than `TEXT`, because H2 maps `TEXT` to a CLOB, and the service rejects longer definitions.
Live data such as votes, answers and room state is not stored in this table.
REST and GraphQL expose the definition as a JSON object, using a `JSON` scalar in GraphQL.

## Consequences

- Positive: New kinds, built-in or plugin, need no migration.
- Positive: Listing, opening and closing work the same for every kind.
- Negative: The database can't check or index fields inside a definition; validation lives in each kind's code.
- Negative: Changing a kind's definition shape later needs handling in code for definitions already stored.

## Alternatives considered

- **A table per kind (class table inheritance):** typed columns and constraints, but a migration and mapping code per kind, and plugins can't add tables.
- **One table with nullable columns for every kind (single table inheritance):** sparse, and it grows with each kind.
- **PostgreSQL `JSONB`:** indexable, but not portable to H2.
- **An attribute-value table:** loses structure and is hard to validate.
