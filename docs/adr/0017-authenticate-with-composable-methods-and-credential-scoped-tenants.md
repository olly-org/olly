# 0017. Authenticate with composable methods and credential-scoped tenants

- Status: Accepted
- Date: 2026-12-20

## Context

Olly runs in two very different shapes: a zero-config standalone binary where anyone on the network can open a poll, and an embedded or multi-tenant deployment where backend integrations, identity providers and browser participants share one service.
A single `auth.mode` enum breaks down as soon as a deployment needs API keys for servers and short-lived JWTs for browser voters at the same time.
ADR 0005 requires `TenantContext` to come strictly from verified credentials and never from client-supplied headers or parameters.
Auth failures should match the rest of Olly's REST error surface by returning RFC 9457 Problem Details rather than empty responses or HTML login redirects.

## Decision

Authentication is configured through independent boolean switches under `olly.auth.*` (`anonymous.enabled`, `api-key.enabled`, `participant-jwt.enabled` and `external-jwt.enabled`) rather than a mutually exclusive mode enum.
`anonymous.enabled` defaults to `true` so standalone deployments and local evaluation work out of the box, while production multi-tenant deployments disable it to require credentials on every API and GraphQL request.
A stateless Spring Security filter inspects only `Authorization: Bearer <token>` and `X-Api-Key: <key>` headers, never query strings and never `X-Tenant-Id`.
When a credential header is present and fails verification, the request is rejected immediately with `401 Unauthorized` (`application/problem+json`) and never falls back to anonymous access.
Verified credentials resolve to one of four `AuthenticatedPrincipal` types (`Anonymous`, `ApiKeyPrincipal`, `ParticipantPrincipal`, `ExternalPrincipal`) and bind `TenantScope` (including SLF4J MDC `tenantId`) for the duration of the request.
API keys and external JWTs receive operator privileges; participant JWTs are restricted to audience operations and cannot manage API keys, mint tokens or mutate host-owned sessions and interactions.
Cross-origin access is opt-in through `olly.auth.allowed-origins`.

## Consequences

- Positive: Deployments can mix API keys, participant JWTs and external JWTs freely without migrating between incompatible modes.
- Positive: Standalone mode keeps zero-config ergonomics while disabling `olly.auth.anonymous.enabled` locks down every API endpoint cleanly.
- Positive: Tenant spoofing via `X-Tenant-Id` or query parameters is structurally impossible because `TenantScope` is populated only from verified principals.
- Positive: Participant tokens cannot escalate to host or API-key management operations.
- Negative: Operators deploying multi-tenant instances must remember to disable anonymous access and configure a persistent participant JWT signing secret.

## Alternatives considered

- **A single `olly.auth.mode` enum (`none`, `api-key`, `jwt`):** cannot combine server-to-server API keys with browser participant JWTs in the same deployment.
- **Trusting an `X-Tenant-Id` header behind a reverse proxy:** fails open on misconfiguration and violates ADR 0005.
- **Falling back to anonymous on invalid tokens when `anonymous.enabled=true`:** hides expired or revoked credentials instead of surfacing clear `401` errors.
- **Session cookies and CSRF tokens:** unnecessary state for an API-first service and incompatible with multi-instance gateways without sticky sessions.
