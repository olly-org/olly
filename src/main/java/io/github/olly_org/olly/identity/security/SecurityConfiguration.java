package io.github.olly_org.olly.identity.security;

import io.github.olly_org.olly.OllyProperties;
import io.github.olly_org.olly.identity.ApiKeyService;
import io.github.olly_org.olly.identity.ParticipantTokenService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.DispatcherType;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer.FrameOptionsConfig;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/** Stateless Spring Security filter chain for REST, GraphQL and browser origins. */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
class SecurityConfiguration {

  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http,
      OllyProperties olly,
      ApiKeyService apiKeys,
      ParticipantTokenService participantTokens,
      ExternalJwtVerifier externalJwt,
      SecurityProblemWriter problems,
      MeterRegistry meters)
      throws Exception {
    OllyAuthenticationFilter authFilter =
        new OllyAuthenticationFilter(
            olly.auth(), apiKeys, participantTokens, externalJwt, problems, meters);
    Counter missingAuth =
        Counter.builder(OllyAuthenticationFilter.AUTH_METRIC)
            .description("HTTP authentication decisions")
            .tag("method", "none")
            .tag("outcome", "rejected")
            .register(meters);

    return http.csrf(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .formLogin(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .cors(Customizer.withDefaults())
        .sessionManagement(
            sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .headers(headers -> headers.frameOptions(FrameOptionsConfig::sameOrigin))
        .exceptionHandling(exceptions ->
            exceptions
                .authenticationEntryPoint((request, response, error) -> {
                  missingAuth.increment();
                  problems.write(
                      request,
                      response,
                      HttpStatus.UNAUTHORIZED,
                      "Unauthorized",
                      "Authentication is required");
                })
                .accessDeniedHandler((request, response, error) ->
                    problems.write(
                        request,
                        response,
                        HttpStatus.FORBIDDEN,
                        "Forbidden",
                        "Insufficient permissions for this operation")))
        .addFilterBefore(authFilter, UsernamePasswordAuthenticationFilter.class)
        .authorizeHttpRequests(auth ->
            auth.dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR)
                .permitAll()
                .requestMatchers(HttpMethod.OPTIONS, "/**")
                .permitAll()
                .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**")
                .permitAll()
                .requestMatchers(
                    "/swagger-ui.html",
                    "/swagger-ui/**",
                    "/v3/api-docs/**",
                    "/h2-console/**",
                    "/ws/rooms/**")
                .permitAll()
                .requestMatchers(
                    HttpMethod.GET,
                    "/",
                    "/index.html",
                    "/host.html",
                    "/play.html",
                    "/room-host.html",
                    "/room-play.html",
                    "/olly.css",
                    "/qr.js",
                    "/favicon.ico")
                .permitAll()
                .requestMatchers("/api/*/api-keys", "/api/*/api-keys/**")
                .hasRole("OPERATOR")
                .requestMatchers("/api/*/webhooks", "/api/*/webhooks/**")
                .hasRole("OPERATOR")
                .requestMatchers(HttpMethod.POST, "/api/*/auth/participant-token")
                .hasRole("OPERATOR")
                .requestMatchers(HttpMethod.POST, "/api/*/sessions", "/api/*/sessions/**")
                .hasRole("OPERATOR")
                .requestMatchers(
                    HttpMethod.POST, "/api/*/interactions/*/open", "/api/*/interactions/*/close")
                .hasRole("OPERATOR")
                .requestMatchers(HttpMethod.POST, "/api/*/rooms")
                .hasRole("OPERATOR")
                .requestMatchers("/actuator/**")
                .hasRole("OPERATOR")
                .anyRequest()
                .authenticated())
        .build();
  }

  @Bean
  CorsConfigurationSource corsConfigurationSource(OllyProperties olly) {
    UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
    List<String> origins = olly.auth().allowedOrigins();
    if (!origins.isEmpty()) {
      CorsConfiguration config = new CorsConfiguration();
      config.setAllowedOrigins(origins);
      config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
      config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Api-Key", "Accept"));
      config.setExposedHeaders(List.of("Location"));
      config.setMaxAge(3600L);
      source.registerCorsConfiguration("/**", config);
    }
    return source;
  }

  /** Prevents Spring Boot's default in-memory user and generated password auto-configuration. */
  @Bean
  AuthenticationManager disabledAuthenticationManager() {
    return authentication -> {
      throw new DisabledException("Password authentication is disabled");
    };
  }
}
