package io.github.olly_org.olly.identity;

import io.github.olly_org.olly.identity.AuthenticatedPrincipal.Anonymous;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ApiKeyPrincipal;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ExternalPrincipal;
import io.github.olly_org.olly.identity.AuthenticatedPrincipal.ParticipantPrincipal;
import io.lettuce.core.RedisClient;
import io.lettuce.core.SetArgs;
import io.lettuce.core.api.StatefulRedisConnection;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link WsTicketStore} backed by Redis / Valkey. Stores tickets with a server-side millisecond TTL
 * and redeems them atomically via {@code GETDEL} so tickets minted on an {@code api} node can be
 * redeemed exactly once on a {@code gateway} node.
 */
final class RedisWsTicketStore implements WsTicketStore, AutoCloseable {
  private static final String TYPE_ANONYMOUS = "anonymous";
  private static final String TYPE_API_KEY = "api-key";
  private static final String TYPE_PARTICIPANT = "participant-jwt";
  private static final String TYPE_EXTERNAL = "external-jwt";

  private final String keyPrefix;
  private final StatefulRedisConnection<String, String> connection;
  private final JsonMapper json;

  RedisWsTicketStore(RedisClient client, String keyPrefix, JsonMapper json) {
    this.keyPrefix = keyPrefix + ":wst:";
    this.connection = client.connect();
    this.json = json;
  }

  @Override
  public void save(String ticketHash, StoredWsTicket ticket, Duration ttl) {
    long ttlMillis = Math.max(1L, ttl.toMillis());
    String payload = json.writeValueAsString(TicketRecord.from(ticket));
    connection.sync().set(key(ticketHash), payload, SetArgs.Builder.px(ttlMillis));
  }

  @Override
  public Optional<StoredWsTicket> consume(String ticketHash) {
    String payload = connection.sync().getdel(key(ticketHash));
    if (payload == null) {
      return Optional.empty();
    }
    return Optional.of(json.readValue(payload, TicketRecord.class).toStoredTicket());
  }

  private String key(String ticketHash) {
    return keyPrefix + ticketHash;
  }

  @Override
  public void close() {
    connection.close();
  }

  private record TicketRecord(
      UUID tenantId,
      String principalType,
      UUID keyId,
      String keyName,
      UUID participantId,
      String subject,
      String issuer,
      UUID roomId,
      String roomToken,
      Instant expiresAt) {

    static TicketRecord from(StoredWsTicket ticket) {
      return switch (ticket.principal()) {
        case Anonymous _ ->
            new TicketRecord(
                ticket.tenantId(),
                TYPE_ANONYMOUS,
                null,
                null,
                null,
                null,
                null,
                ticket.roomId(),
                ticket.roomToken(),
                ticket.expiresAt());
        case ApiKeyPrincipal apiKey ->
            new TicketRecord(
                ticket.tenantId(),
                TYPE_API_KEY,
                apiKey.keyId(),
                apiKey.name(),
                null,
                null,
                null,
                ticket.roomId(),
                ticket.roomToken(),
                ticket.expiresAt());
        case ParticipantPrincipal participant ->
            new TicketRecord(
                ticket.tenantId(),
                TYPE_PARTICIPANT,
                null,
                null,
                participant.participantId(),
                null,
                null,
                ticket.roomId(),
                ticket.roomToken(),
                ticket.expiresAt());
        case ExternalPrincipal external ->
            new TicketRecord(
                ticket.tenantId(),
                TYPE_EXTERNAL,
                null,
                null,
                null,
                external.subject(),
                external.issuer(),
                ticket.roomId(),
                ticket.roomToken(),
                ticket.expiresAt());
      };
    }

    StoredWsTicket toStoredTicket() {
      AuthenticatedPrincipal principal =
          switch (principalType) {
            case TYPE_ANONYMOUS -> new Anonymous(tenantId);
            case TYPE_API_KEY -> new ApiKeyPrincipal(tenantId, keyId, keyName);
            case TYPE_PARTICIPANT -> new ParticipantPrincipal(tenantId, participantId);
            case TYPE_EXTERNAL -> new ExternalPrincipal(tenantId, subject, issuer);
            default ->
                throw new IllegalStateException("Unknown principal type '" + principalType + "'");
          };
      return new StoredWsTicket(tenantId, principal, roomId, roomToken, expiresAt);
    }
  }
}
