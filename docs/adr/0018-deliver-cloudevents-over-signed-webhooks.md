# 0018. Deliver CloudEvents over signed, SSRF-protected webhooks

- Status: Accepted
- Date: 2026-12-21

## Context

Embedded deployments need Olly to notify host applications when sessions open or close, interactions finalize results, or interactive room rounds reveal scores.
Polling Olly's REST API adds latency and load, while custom ad-hoc webhook payload shapes force every integrator to write bespoke parsing and verification code.
Allowing tenants to register arbitrary callback URLs also introduces classic SSRF risks against loopback services, private networks, cloud metadata endpoints (`169.254.169.254`), DNS rebinding and HTTP redirects.
Failing receivers must not block delivery for healthy tenants or drop events during brief outages.

## Decision

The `integration` module translates domain events from `session`, `voting` and `room` into CNCF CloudEvents v1.0 structured JSON (`application/cloudevents+json`) using versioned reverse-DNS event types documented as JSON Schemas under `docs/contracts/cloudevents/`.
Tenants manage webhook subscriptions through REST (`/api/v1/webhooks`) and GraphQL with operator privileges; each webhook receives a unique `whsec_` HMAC-SHA256 signing secret returned once at creation.
Every webhook URL is validated at registration and again immediately before dispatch: only `https://` is permitted by default, embedded credentials are rejected, and all resolved IPv4/IPv6 addresses must be globally routable (blocking loopback, RFC 1918 private ranges, link-local/cloud metadata, CGNAT, multicast, IPv6 ULA and IPv4-mapped IPv6 bypasses).
Local development and tests can opt into private or `http://` targets explicitly via `olly.integration.allow-private-webhook-urls=true`.
Outbound deliveries are persisted in `webhook_deliveries`, signed with a Stripe-style `X-Olly-Signature: t=<epoch>,v1=<hex>` header over `<epoch>.<body>`, sent with redirects disabled (`HttpClient.Redirect.NEVER`), retried with exponential backoff, and protected by a per-webhook consecutive-failure circuit breaker.

## Consequences

- Positive: Consumers can validate events against published CNCF CloudEvents v1.0 schemas and verify authenticity and replay windows with standard HMAC-SHA256.
- Positive: Re-validating DNS before connect and disabling redirects closes both direct SSRF and DNS-rebinding/redirect SSRF vectors.
- Positive: Persisting deliveries with exponential backoff and a per-webhook circuit breaker isolates slow or down receivers from other tenants.
- Negative: Webhook signing secrets must be stored in readable form by Olly to sign outbound payloads, so database access controls remain security-critical.

## Alternatives considered

- **Publish raw internal Java event records as JSON:** couples external integrators to internal refactoring and lacks standard envelope fields (`id`, `source`, `type`, `time`).
- **Deliver webhooks inline inside domain service transactions:** ties user-facing API latency and availability to third-party HTTP receivers.
- **Follow HTTP 3xx redirects during delivery:** lets a benign public endpoint redirect Olly's HTTP client to internal metadata or loopback addresses.
- **Validate webhook URLs only on registration:** leaves a DNS-rebinding window between registration and delivery.
