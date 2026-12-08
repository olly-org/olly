# 0011. Gate entry points by deployment role

- Status: Accepted
- Date: 2026-12-08

## Context

Every instance runs the same jar, and `olly.node.roles` decides whether it serves HTTP, holds client connections, or processes events.
Modules organise code by business capability, and nearly every module has code for more than one role.

## Decision

`@ConditionalOnRole` registers a bean only when the instance runs the given role.
It is placed on entry points: controllers, socket handlers, consumers and schedulers.
Services and repositories stay unconditional, so any role can use them.
The condition reads `olly.node.roles` from the environment and defaults to every role.

## Consequences

- Positive: One artifact serves every topology, and roles combine freely on an instance.
- Positive: Modules stay organised by capability rather than by deployment.
- Negative: Each new entry point must remember its annotation.

## Alternatives considered

- **One build per role:** more artifacts, and roles can't be combined on one instance.
- **Gating whole modules:** modules don't line up with roles.
- **Spring profiles:** untyped, and easy to combine incorrectly.

Grafana Mimir's `-target` and Elasticsearch's `node.roles` select components per instance in the same way.
