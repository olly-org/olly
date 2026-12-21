package io.github.olly_org.olly.integration;

import io.github.olly_org.olly.TestcontainersConfiguration;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
class PostgresWebhookServiceTests extends AbstractWebhookServiceTests {}
