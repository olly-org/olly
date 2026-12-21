package io.github.olly_org.olly.session;

import io.github.olly_org.olly.Ids;
import io.github.olly_org.olly.identity.TenantContext;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SessionService {
  private static final int MAX_JOIN_CODE_ATTEMPTS = 3;

  private final SessionRepository sessions;
  private final SessionTypes types;
  private final JoinCodes joinCodes;
  private final TenantContext tenants;
  private final ApplicationEventPublisher events;
  private final TransactionTemplate transactions;
  private final Clock clock;

  SessionService(
      SessionRepository sessions,
      SessionTypes types,
      JoinCodes joinCodes,
      TenantContext tenants,
      ApplicationEventPublisher events,
      TransactionTemplate transactions,
      Clock clock) {
    this.sessions = sessions;
    this.types = types;
    this.joinCodes = joinCodes;
    this.tenants = tenants;
    this.events = events;
    this.transactions = transactions;
    this.clock = clock;
  }

  public Session create(SessionKind kind) {
    types.require(kind);
    UUID tenantId = tenants.currentTenantId();
    for (int attempt = 1; ; attempt++) {
      Session session = Session.open(Ids.newId(), tenantId, joinCodes.next(), kind);
      try {
        return transactions.execute(_ -> {
          Session saved = sessions.save(session);
          events.publishEvent(
              new SessionCreated(
                  saved.getId(),
                  saved.getTenantId(),
                  saved.getKind(),
                  saved.getJoinCode(),
                  saved.getCreatedAt()));
          return saved;
        });
      } catch (RuntimeException e) {
        if (!isDuplicateKey(e) || attempt == MAX_JOIN_CODE_ATTEMPTS) {
          throw e;
        }
      }
    }
  }

  public Optional<Session> find(UUID id) {
    return sessions.findByTenantIdAndId(tenants.currentTenantId(), id);
  }

  public Optional<Session> findByJoinCode(String joinCode) {
    return sessions.findByTenantIdAndLiveJoinCode(
        tenants.currentTenantId(), joinCode.toUpperCase(Locale.ROOT));
  }

  @Transactional
  public Session close(UUID id) {
    Session session = find(id).orElseThrow(() -> new SessionNotFoundException(id));
    session.close(clock.instant());
    Session saved = sessions.save(session);
    events.publishEvent(
        new SessionClosed(
            saved.getId(), saved.getTenantId(), saved.getKind(), saved.getClosedAt()));
    return saved;
  }

  private static boolean isDuplicateKey(Throwable e) {
    for (Throwable cause = e; cause != null; cause = cause.getCause()) {
      if (cause instanceof DuplicateKeyException) {
        return true;
      }
    }
    return false;
  }
}
