# 0013. Compose interaction kinds from voting stages

- Status: Accepted
- Date: 2026-12-09

## Context

Polls, quiz questions, ratings, word clouds and Jackbox-style voting rounds all take input from participants, count it, decide an outcome and sometimes award points.
They differ in the rules at each step: a poll takes one of its options, a word cloud takes free text, a poll's outcome is the most-voted option, and a quiz awards points for the right answer.
ADR 0012 lets new kinds store their settings without a migration; their vote handling should be just as easy to add.

## Decision

The voting module splits vote handling into four stages, each an interface:

- `InputType` checks a participant's input and returns the value to count.
- `Aggregator` keeps the running count of an interaction's votes.
- `Resolver` decides the outcome from the final counts, including the tie rule.
- `Scorer` awards points once the outcome is final.

A `Recipe` picks one implementation of each stage for an interaction kind, and each recipe is a bean.
`poll` is choice input, counting each participant's latest vote, plurality with every tied option winning, and no points.
Session's `InteractionType` still owns a kind's definition; voting's recipe owns how its votes are handled.
Votes name their interaction's kind, so a consumer of the vote log picks the recipe without a lookup.
A kind without a recipe doesn't accept votes.

## Consequences

- Positive: A new kind reuses existing stages and adds only the ones it needs, such as a quiz's scorer.
- Positive: Each stage is small and tested on its own.
- Neutral: Stage inputs will grow as kinds need more context, such as a quiz's answer key.
- Negative: A kind is defined in two places: its `InteractionType` in session and its `Recipe` in voting.

## Alternatives considered

- **One handler class per kind:** simplest for one kind, but each kind repeats counting and outcome rules.
- **A rules engine or scripts:** flexible, but much harder to test and to make fast.
- **Recipes in configuration properties:** no code for a new kind, but premature while every kind also needs an `InteractionType` in code.
