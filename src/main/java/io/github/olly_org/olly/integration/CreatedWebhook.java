package io.github.olly_org.olly.integration;

/** Returned once when creating a webhook so the caller can store the signing secret. */
public record CreatedWebhook(WebhookSummary webhook, String signingSecret) {}
