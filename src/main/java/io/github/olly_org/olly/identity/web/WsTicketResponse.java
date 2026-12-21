package io.github.olly_org.olly.identity.web;

import io.github.olly_org.olly.identity.IssuedWsTicket;
import java.time.Instant;
import java.util.UUID;

record WsTicketResponse(String ticket, UUID roomId, Instant expiresAt) {
  static WsTicketResponse from(IssuedWsTicket issued) {
    return new WsTicketResponse(issued.ticket(), issued.roomId(), issued.expiresAt());
  }
}
