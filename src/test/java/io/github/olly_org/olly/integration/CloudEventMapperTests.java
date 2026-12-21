package io.github.olly_org.olly.integration;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.room.RoomRoundRevealed;
import io.github.olly_org.olly.session.InteractionClosed;
import io.github.olly_org.olly.session.InteractionKind;
import io.github.olly_org.olly.session.InteractionOpened;
import io.github.olly_org.olly.session.SessionClosed;
import io.github.olly_org.olly.session.SessionCreated;
import io.github.olly_org.olly.session.SessionKind;
import io.github.olly_org.olly.voting.InteractionResultFinalized;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class CloudEventMapperTests {
  private static final Path SCHEMAS_DIR = Path.of("docs/contracts/cloudevents");
  private static final Instant NOW = Instant.parse("2026-12-21T01:10:00Z");

  private final JsonMapper json = JsonMapper.builder().build();
  private final CloudEventMapper mapper = new CloudEventMapper();

  @Test
  void mapsAllDomainEventsToCloudEventsV1MatchingPublishedSchemas() throws Exception {
    UUID tenantId = UUID.randomUUID();
    UUID sessionId = UUID.randomUUID();
    UUID interactionId = UUID.randomUUID();
    UUID roomId = UUID.randomUUID();
    UUID alice = UUID.randomUUID();

    MappedCloudEvent sessionCreated =
        mapper.from(new SessionCreated(sessionId, tenantId, SessionKind.POLL, "ABCD23", NOW));
    MappedCloudEvent sessionClosed =
        mapper.from(new SessionClosed(sessionId, tenantId, SessionKind.POLL, NOW.plusSeconds(30)));
    MappedCloudEvent interactionOpened =
        mapper.from(
            new InteractionOpened(
                interactionId,
                sessionId,
                tenantId,
                InteractionKind.QUIZ,
                Set.of("2", "1"),
                NOW,
                "2"));
    MappedCloudEvent interactionClosed =
        mapper.from(new InteractionClosed(interactionId, tenantId, NOW.plusSeconds(10)));
    MappedCloudEvent resultFinalized =
        mapper.from(
            new InteractionResultFinalized(
                interactionId,
                sessionId,
                tenantId,
                Map.of("1", 1L, "2", 3L),
                List.of("2"),
                Map.of(alice, 1000L),
                NOW.plusSeconds(12)));
    MappedCloudEvent roundRevealed =
        mapper.from(
            new RoomRoundRevealed(
                roomId,
                sessionId,
                tenantId,
                SessionKind.PROMPT,
                7L,
                Map.of(alice, 500L),
                NOW.plusSeconds(20)));

    List<MappedCloudEvent> all =
        List.of(
            sessionCreated,
            sessionClosed,
            interactionOpened,
            interactionClosed,
            resultFinalized,
            roundRevealed);

    JsonNode envelopeSchema =
        json.readTree(Files.readString(SCHEMAS_DIR.resolve("envelope.schema.json")));
    Set<String> seenTypes = new HashSet<>();

    for (MappedCloudEvent mapped : all) {
      assertThat(mapped.tenantId()).isEqualTo(tenantId);
      JsonNode serialized = json.readTree(json.writeValueAsString(mapped.event()));

      assertMatchesSchemaKeys(serialized, envelopeSchema);
      assertThat(serialized.get("specversion").stringValue()).isEqualTo("1.0");
      assertThat(UUID.fromString(serialized.get("id").stringValue())).isNotNull();
      assertThat(serialized.get("source").stringValue()).isEqualTo("/tenants/" + tenantId);
      assertThat(serialized.get("datacontenttype").stringValue()).isEqualTo("application/json");

      String type = serialized.get("type").stringValue();
      seenTypes.add(type);
      String schemaFile = type.substring("io.github.olly.".length()) + ".schema.json";
      JsonNode dataSchema = json.readTree(Files.readString(SCHEMAS_DIR.resolve(schemaFile)));
      assertMatchesSchemaKeys(serialized.get("data"), dataSchema);
    }

    assertThat(seenTypes).containsExactlyInAnyOrderElementsOf(CloudEventTypes.ALL);

    // Quiz correctChoice must never leak into interaction.opened.v1 payloads.
    assertThat(interactionOpened.event().data()).doesNotContainKey("correctChoice");
    assertThat(interactionOpened.event().data().get("choices")).isEqualTo(List.of("1", "2"));
  }

  private static void assertMatchesSchemaKeys(JsonNode instance, JsonNode schema) {
    assertThat(instance.isObject()).isTrue();
    Set<String> allowed = new HashSet<>();
    schema.get("properties").propertyNames().forEach(allowed::add);

    for (JsonNode required : schema.get("required")) {
      String field = required.stringValue();
      assertThat(instance.has(field))
          .as("Expected required property '%s' for schema %s", field, schema.get("title"))
          .isTrue();
    }
    if (schema.has("additionalProperties") && !schema.get("additionalProperties").booleanValue()) {
      instance
          .propertyNames()
          .forEach(field ->
              assertThat(allowed)
                  .as("Unexpected property '%s' for schema %s", field, schema.get("title"))
                  .contains(field));
    }
  }
}
