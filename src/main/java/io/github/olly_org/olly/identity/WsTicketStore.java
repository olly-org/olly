package io.github.olly_org.olly.identity;

import java.time.Duration;
import java.util.Optional;

/** Backing store for single-use WebSocket tickets keyed by SHA-256 hash. */
interface WsTicketStore {
  void save(String ticketHash, StoredWsTicket ticket, Duration ttl);

  /** Atomically removes and returns the ticket for {@code ticketHash}, if present. */
  Optional<StoredWsTicket> consume(String ticketHash);
}
