package io.github.olly_org.olly.voting.stage;

import io.github.olly_org.olly.session.InteractionKind;

/** The stages one interaction kind is built from. Register one bean per kind. */
public record Recipe(
    InteractionKind kind,
    InputType input,
    Aggregator aggregator,
    Resolver resolver,
    Scorer scorer) {}
