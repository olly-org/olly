package io.github.olly_org.olly.integration;

import java.time.Instant;
import java.util.Map;

/**
 * CNCF CloudEvents v1.0 structured-mode JSON envelope ({@value #MEDIA_TYPE}). Field names follow
 * the CloudEvents v1.0 JSON format specification verbatim.
 */
public record CloudEvent(
    String specversion,
    String id,
    String source,
    String type,
    Instant time,
    String datacontenttype,
    String subject,
    Map<String, Object> data) {
  public static final String SPEC_VERSION = "1.0";
  public static final String JSON_CONTENT_TYPE = "application/json";
  public static final String MEDIA_TYPE = "application/cloudevents+json";

  public CloudEvent {
    data = Map.copyOf(data);
  }
}
