package io.github.olly_org.olly;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.olly_org.olly.OllyProperties.NodeSettings.Role;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class OnRoleConditionTests {
  private final ApplicationContextRunner runner =
      new ApplicationContextRunner().withUserConfiguration(Config.class);

  @Test
  void registersEveryRoleByDefault() {
    runner.run(
        context ->
            assertThat(context).hasBean("apiBean").hasBean("coreBean").hasBean("gatewayBean"));
  }

  @Test
  void registersOnlyBeansForConfiguredRoles() {
    runner
        .withPropertyValues("olly.node.roles=api,core")
        .run(
            context ->
                assertThat(context)
                    .hasBean("apiBean")
                    .hasBean("coreBean")
                    .doesNotHaveBean("gatewayBean"));
  }

  @Test
  void readsRolesFromEnvironmentVariableFormat() {
    runner
        .withPropertyValues("olly.node.roles=gateway")
        .run(
            context ->
                assertThat(context)
                    .hasBean("gatewayBean")
                    .doesNotHaveBean("apiBean")
                    .doesNotHaveBean("coreBean"));
  }

  @Configuration(proxyBeanMethods = false)
  static class Config {
    @Bean
    @ConditionalOnRole(Role.API)
    String apiBean() {
      return "api";
    }

    @Bean
    @ConditionalOnRole(Role.CORE)
    String coreBean() {
      return "core";
    }

    @Bean
    @ConditionalOnRole(Role.GATEWAY)
    String gatewayBean() {
      return "gateway";
    }
  }
}
