package io.github.olly_org.olly;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Returns 404 for the built-in static host and participant pages when {@code
 * olly.ui.enabled=false}.
 */
@Configuration(proxyBeanMethods = false)
class HeadlessUiConfiguration implements WebMvcConfigurer {
  private static final String[] UI_PATHS = {
    "/",
    "/index.html",
    "/host.html",
    "/play.html",
    "/room-host.html",
    "/room-play.html",
    "/olly.css",
    "/qr.js"
  };

  private final OllyProperties olly;

  HeadlessUiConfiguration(OllyProperties olly) {
    this.olly = olly;
  }

  @Override
  public void addInterceptors(InterceptorRegistry registry) {
    if (!olly.ui().enabled()) {
      registry
          .addInterceptor(
              new HandlerInterceptor() {
                @Override
                public boolean preHandle(
                    HttpServletRequest request, HttpServletResponse response, Object handler) {
                  response.setStatus(HttpStatus.NOT_FOUND.value());
                  return false;
                }
              })
          .addPathPatterns(UI_PATHS);
    }
  }
}
