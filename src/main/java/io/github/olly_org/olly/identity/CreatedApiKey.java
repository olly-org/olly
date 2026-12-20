package io.github.olly_org.olly.identity;

/** Returned once when an API key is created, carrying the plaintext secret key. */
public record CreatedApiKey(ApiKeySummary key, String secretKey) {}
