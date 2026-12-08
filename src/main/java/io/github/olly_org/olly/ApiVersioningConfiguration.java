package io.github.olly_org.olly;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ApiVersionConfigurer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Versions REST under /api/v{n}; other endpoints such as /graphql and /actuator are unversioned.
 */
@Configuration(proxyBeanMethods = false)
class ApiVersioningConfiguration implements WebMvcConfigurer {
  @Override
  public void configureApiVersioning(ApiVersionConfigurer configurer) {
    configurer
        .usePathSegment(1, path -> path.value().startsWith("/api/"))
        .setVersionRequired(false)
        .addSupportedVersions("1");
  }
}
