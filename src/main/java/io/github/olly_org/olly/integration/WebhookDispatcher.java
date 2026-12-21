package io.github.olly_org.olly.integration;

import io.github.olly_org.olly.ConditionalOnRole;
import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.OllyProperties.IntegrationSettings;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.integration.WebhookDelivery.State;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Polls due {@code PENDING} webhook deliveries, re-validates destination URLs against SSRF before
 * connecting, sends signed CloudEvents with redirects disabled, retries with exponential backoff,
 * and opens a per-webhook circuit breaker after repeated failures.
 */
@ConditionalOnRole(Role.CORE)
@Component
class WebhookDispatcher {
  private static final Logger logger = LoggerFactory.getLogger(WebhookDispatcher.class);
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
  private static final long POLL_DELAY_MS = 200;

  private final WebhookRepository webhooks;
  private final WebhookDeliveryRepository deliveries;
  private final WebhookUrlValidator urlValidator;
  private final IntegrationSettings settings;
  private final Clock clock;
  private final HttpClient httpClient;
  private final AtomicBoolean polling = new AtomicBoolean(false);

  WebhookDispatcher(
      WebhookRepository webhooks,
      WebhookDeliveryRepository deliveries,
      WebhookUrlValidator urlValidator,
      OllyProperties olly,
      Clock clock) {
    this.webhooks = webhooks;
    this.deliveries = deliveries;
    this.urlValidator = urlValidator;
    this.settings = olly.integration();
    this.clock = clock;
    this.httpClient =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(CONNECT_TIMEOUT)
            .build();
  }

  @PreDestroy
  void shutdown() {
    httpClient.close();
  }

  @Scheduled(fixedDelay = POLL_DELAY_MS)
  void dispatchDue() {
    if (!polling.compareAndSet(false, true)) {
      return;
    }
    try {
      Instant now = clock.instant();
      List<WebhookDelivery> due =
          deliveries.findTop50ByStateAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscIdAsc(
              State.PENDING, now);
      for (WebhookDelivery delivery : due) {
        processOne(delivery);
      }
    } finally {
      polling.set(false);
    }
  }

  private void processOne(WebhookDelivery delivery) {
    Instant now = clock.instant();
    Webhook webhook = webhooks.findById(delivery.getWebhookId()).orElse(null);
    if (webhook == null || !webhook.isEnabled()) {
      delivery.markFailedWithoutAttempt("Webhook is disabled or deleted");
      deliveries.save(delivery);
      return;
    }

    if (webhook.isCircuitOpen(now)) {
      delivery.defer(webhook.getCircuitOpenUntil(), "Webhook circuit breaker is open");
      deliveries.save(delivery);
      return;
    }

    URI target;
    try {
      target = urlValidator.validate(webhook.getUrl());
    } catch (InvalidWebhookUrlException e) {
      recordFailure(webhook, delivery, null, "Blocked by URL validation: " + e.getMessage(), now);
      return;
    }

    byte[] body = delivery.getPayload().getBytes(StandardCharsets.UTF_8);
    String signature = WebhookSigner.sign(webhook.getSigningSecret(), now, body);
    HttpRequest request =
        HttpRequest.newBuilder(target)
            .timeout(REQUEST_TIMEOUT)
            .header("Content-Type", CloudEvent.MEDIA_TYPE)
            .header("User-Agent", "Olly-Webhooks/1.0")
            .header(WebhookSigner.WEBHOOK_ID_HEADER, webhook.getId().toString())
            .header(WebhookSigner.TIMESTAMP_HEADER, Long.toString(now.getEpochSecond()))
            .header(WebhookSigner.SIGNATURE_HEADER, signature)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body))
            .build();

    try {
      HttpResponse<Void> response =
          httpClient.send(request, HttpResponse.BodyHandlers.discarding());
      int status = response.statusCode();
      Instant finished = clock.instant();
      if (status >= 200 && status < 300) {
        delivery.markDelivered(status, finished);
        deliveries.save(delivery);
        webhook.recordSuccess();
        saveWebhookQuietly(webhook);
      } else if (status >= 300 && status < 400) {
        recordFailure(
            webhook,
            delivery,
            status,
            "Redirect responses are not followed (HTTP " + status + ")",
            finished);
      } else {
        recordFailure(webhook, delivery, status, "Receiver returned HTTP " + status, finished);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      recordFailure(webhook, delivery, null, "Delivery interrupted", clock.instant());
    } catch (IOException | RuntimeException e) {
      String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
      recordFailure(webhook, delivery, null, message, clock.instant());
    }
  }

  private void recordFailure(
      Webhook webhook, WebhookDelivery delivery, Integer statusCode, String error, Instant now) {
    int attemptNumber = delivery.getAttempts() + 1;
    Instant retryAt = now.plus(backoffDelay(attemptNumber));
    delivery.recordAttemptFailure(statusCode, error, settings.maxDeliveryAttempts(), retryAt);
    deliveries.save(delivery);

    webhook.recordFailure(settings.circuitFailureThreshold(), now.plus(settings.circuitCooldown()));
    saveWebhookQuietly(webhook);
  }

  Duration backoffDelay(int attemptNumber) {
    int shift = Math.min(2 * Math.max(attemptNumber - 1, 0), 16);
    return settings.retryBaseDelay().multipliedBy(1L << shift);
  }

  private void saveWebhookQuietly(Webhook webhook) {
    try {
      webhooks.save(webhook);
    } catch (OptimisticLockingFailureException e) {
      logger.debug(
          "Concurrent update to webhook {}; skipping circuit state write", webhook.getId());
    }
  }
}
