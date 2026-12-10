# 0014. Close interactions at an instant and finalize results after a grace period

- Status: Proposed
- Date: 2026-12-10

## Context

A host closes an interaction while participants are still voting and changing their votes.
The result must be exact: everyone should be able to agree which votes counted.
Votes are accepted without reading the database, and voting learns that an interaction opened or closed from session's events a few milliseconds after the commit.
A vote is stamped when it's received, and may still be on its way through the vote log when the interaction closes.
The live count keeps only each participant's latest vote, so a vote changed after the close replaces the one that should count.

## Decision

Closing records `closedAt` and moves the interaction straight to `CLOSED`.
A vote counts if it was received at or before `closedAt`, and only then.
Voting stops accepting votes when it hears of the close; a vote received in between is acknowledged but doesn't count.
While an interaction is open, the core role keeps all of its votes in memory, in the order they arrived.
At `closedAt` plus `olly.voting.close-grace` (2 seconds by default), it recounts the votes received by the close with the kind's aggregator and resolves the outcome with its resolver.
It saves the counts and winners in `interaction_results`, publishes them as the final tally snapshot, and forgets the votes.
The saved result is the record; raw votes aren't kept, so a result can't be recounted later.

## Consequences

- Positive: The result follows one rule that a client can check: received by `closedAt`.
- Positive: No new lifecycle category; ADR 0006 keeps `state` to `DRAFT`, `OPEN` and `CLOSED`.
- Positive: Accepting a vote still doesn't touch the database.
- Neutral: A result appears about a grace period after the close, not with it.
- Negative: A vote acknowledged just after the close doesn't count, and its sender isn't told.
- Negative: Memory grows with the votes of each open interaction, not just with its participants.
- Negative: An instance that restarts while an interaction is open loses its votes, so that interaction gets no result.
- Negative: With several API instances, clock skew between them shifts which votes count by as much as the skew.

## Alternatives considered

- **A `CLOSING` state until the result is final:** a new platform lifecycle category and a migration, for a phase that lasts a grace period.
- **Checking the database on every vote:** exact acceptance, but every vote would read the database.
- **Storing every vote:** recounts would be possible, but the database would take the full vote volume.
- **Using the live count as the result:** it includes votes received after the close and loses earlier votes changed after it.
