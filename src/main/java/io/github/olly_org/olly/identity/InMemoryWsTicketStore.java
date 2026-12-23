package io.github.olly_org.olly.identity;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

final class InMemoryWsTicketStore implements WsTicketStore {
  private final ConcurrentHashMap<String, StoredWsTicket> tickets = new ConcurrentHashMap<>();
  private final Clock clock;

  InMemoryWsTicketStore(Clock clock) {
    this.clock = clock;
  }

  @Override
  public void save(String ticketHash, StoredWsTicket ticket, Duration ttl) {
    Instant now = clock.instant();
    tickets.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().expiresAt()));
    tickets.put(ticketHash, ticket);
  }

  @Override
  public Optional<StoredWsTicket> consume(String ticketHash) {
    return Optional.ofNullable(tickets.remove(ticketHash));
  }
}
