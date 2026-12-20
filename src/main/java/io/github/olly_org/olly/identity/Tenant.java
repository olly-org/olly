package io.github.olly_org.olly.identity;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.annotation.Transient;
import org.springframework.data.domain.Persistable;
import org.springframework.data.relational.core.mapping.Table;

/** An isolated owner of data in an Olly deployment. */
@Table("tenants")
public class Tenant implements Persistable<UUID> {
  static final int MAX_SLUG_LENGTH = 64;
  static final int MAX_NAME_LENGTH = 200;
  private static final Pattern SLUG_FORMAT = Pattern.compile("[a-z][a-z0-9-]*");

  @Id private final UUID id;
  private final String slug;
  private final String name;
  @CreatedDate private Instant createdAt;
  @LastModifiedDate private Instant updatedAt;
  @Transient private final boolean isNew;

  @PersistenceCreator
  Tenant(UUID id, String slug, String name, Instant createdAt, Instant updatedAt) {
    this(id, slug, name, createdAt, updatedAt, false);
  }

  private Tenant(
      UUID id, String slug, String name, Instant createdAt, Instant updatedAt, boolean isNew) {
    this.id = Objects.requireNonNull(id, "id");
    this.slug = validateSlug(slug);
    this.name = validateName(name);
    this.createdAt = createdAt;
    this.updatedAt = updatedAt;
    this.isNew = isNew;
  }

  static Tenant create(UUID id, String slug, String name) {
    return new Tenant(id, slug, name, null, null, true);
  }

  @Override
  public UUID getId() {
    return id;
  }

  @Override
  public boolean isNew() {
    return isNew;
  }

  public String getSlug() {
    return slug;
  }

  public String getName() {
    return name;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getUpdatedAt() {
    return updatedAt;
  }

  private static String validateSlug(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException("Tenant slug must not be blank.");
    }
    String slug = raw.strip();
    if (slug.length() > MAX_SLUG_LENGTH || !SLUG_FORMAT.matcher(slug).matches()) {
      throw new IllegalArgumentException("Invalid tenant slug: " + slug);
    }
    return slug;
  }

  private static String validateName(String raw) {
    if (raw == null || raw.isBlank()) {
      throw new IllegalArgumentException("Tenant name must not be blank.");
    }
    String name = raw.strip();
    if (name.length() > MAX_NAME_LENGTH) {
      throw new IllegalArgumentException(
          "Tenant name can be at most " + MAX_NAME_LENGTH + " characters.");
    }
    return name;
  }
}
