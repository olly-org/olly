package io.github.olly_org.olly;

import io.github.olly_org.olly.OllyProperties.AuthSettings;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Logs how this instance runs once it's ready, so operators can check it at a glance. */
@Component
class StartupReport {
  private static final Logger logger = LoggerFactory.getLogger(StartupReport.class);

  private final OllyProperties olly;
  private final DataSource dataSource;

  StartupReport(OllyProperties olly, DataSource dataSource) {
    this.olly = olly;
    this.dataSource = dataSource;
  }

  @EventListener(ApplicationReadyEvent.class)
  void report() {
    logger.info(describe());
  }

  String describe() {
    return ("Olly is running in %s mode with roles %s; auth: %s, ui: %s, pub/sub: %s,"
            + " event log: %s, database: %s")
        .formatted(
            name(olly.mode()),
            olly.node().roles().stream()
                .map(StartupReport::name)
                .sorted()
                .collect(Collectors.joining(", ")),
            authMethods(),
            olly.ui().enabled() ? "enabled" : "headless",
            name(olly.pubsub().type()),
            name(olly.eventLog().type()),
            database());
  }

  private String authMethods() {
    AuthSettings auth = olly.auth();
    List<String> enabled = new ArrayList<>();
    if (auth.anonymous().enabled()) {
      enabled.add("anonymous");
    }
    if (auth.apiKey().enabled()) {
      enabled.add("api-key");
    }
    if (auth.externalJwt().enabled()) {
      enabled.add("external-jwt");
    }
    if (auth.participantJwt().enabled()) {
      enabled.add("participant-jwt");
    }
    return enabled.isEmpty() ? "none" : String.join(", ", enabled);
  }

  /** The database product and its URL without parameters, which may hold credentials. */
  private String database() {
    try (Connection connection = dataSource.getConnection()) {
      DatabaseMetaData metadata = connection.getMetaData();
      return metadata.getDatabaseProductName() + " at " + metadata.getURL().split("[;?]", 2)[0];
    } catch (SQLException e) {
      return "unavailable (" + e.getMessage() + ")";
    }
  }

  private static String name(Enum<?> value) {
    return value.name().toLowerCase(Locale.ROOT).replace('_', '-');
  }
}
