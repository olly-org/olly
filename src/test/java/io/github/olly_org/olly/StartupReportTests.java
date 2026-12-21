package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.OllyProperties.AuthSettings;
import io.github.olly_org.olly.OllyProperties.AuthSettings.AnonymousSettings;
import io.github.olly_org.olly.OllyProperties.AuthSettings.ApiKeyAuthSettings;
import io.github.olly_org.olly.OllyProperties.AuthSettings.ExternalJwtSettings;
import io.github.olly_org.olly.OllyProperties.AuthSettings.ParticipantJwtSettings;
import io.github.olly_org.olly.OllyProperties.AuthSettings.WsTicketSettings;
import io.github.olly_org.olly.OllyProperties.EventLogSettings;
import io.github.olly_org.olly.OllyProperties.IntegrationSettings;
import io.github.olly_org.olly.OllyProperties.Mode;
import io.github.olly_org.olly.OllyProperties.NodeSettings;
import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import io.github.olly_org.olly.OllyProperties.PubSubSettings;
import io.github.olly_org.olly.OllyProperties.RoomSettings;
import io.github.olly_org.olly.OllyProperties.UiSettings;
import io.github.olly_org.olly.OllyProperties.VotingSettings;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class StartupReportTests {

  @Test
  void namesTheModeRolesAdaptersAndDatabaseWithoutUrlParameters() {
    OllyProperties olly =
        new OllyProperties(
            Mode.STANDALONE,
            new NodeSettings(Set.of(Role.GATEWAY, Role.API, Role.CORE)),
            new PubSubSettings(PubSubSettings.Type.IN_MEMORY),
            new EventLogSettings(EventLogSettings.Type.IN_MEMORY),
            new VotingSettings(Duration.ofSeconds(2)),
            new RoomSettings(List.of()),
            AuthSettings.defaults(),
            new UiSettings(true),
            IntegrationSettings.defaults());
    StartupReport report =
        new StartupReport(
            olly, new DriverManagerDataSource("jdbc:h2:mem:startup;DB_CLOSE_DELAY=-1", "sa", ""));

    assertThat(report.describe())
        .isEqualTo(
            "Olly is running in standalone mode with roles api, core, gateway;"
                + " auth: anonymous, api-key, participant-jwt, ui: enabled,"
                + " pub/sub: in-memory, event log: in-memory, database: H2 at jdbc:h2:mem:startup");
  }

  @Test
  void describesHardenedHeadlessDeploymentAuthMethods() {
    OllyProperties olly =
        new OllyProperties(
            Mode.STANDALONE,
            new NodeSettings(Set.of(Role.GATEWAY, Role.API, Role.CORE)),
            new PubSubSettings(PubSubSettings.Type.IN_MEMORY),
            new EventLogSettings(EventLogSettings.Type.IN_MEMORY),
            new VotingSettings(Duration.ofSeconds(2)),
            new RoomSettings(List.of()),
            new AuthSettings(
                new AnonymousSettings(false),
                new ApiKeyAuthSettings(true),
                new ParticipantJwtSettings(false, "", Duration.ofHours(2)),
                new ExternalJwtSettings(
                    true,
                    "https://idp.example.test",
                    "0123456789abcdef0123456789abcdef",
                    "tenant_id"),
                new WsTicketSettings(Duration.ofSeconds(30)),
                List.of()),
            new UiSettings(false),
            IntegrationSettings.defaults());
    StartupReport report =
        new StartupReport(
            olly, new DriverManagerDataSource("jdbc:h2:mem:startup2;DB_CLOSE_DELAY=-1", "sa", ""));

    assertThat(report.describe())
        .isEqualTo(
            "Olly is running in standalone mode with roles api, core, gateway;"
                + " auth: api-key, external-jwt, ui: headless,"
                + " pub/sub: in-memory, event log: in-memory, database: H2 at jdbc:h2:mem:startup2");
  }
}
