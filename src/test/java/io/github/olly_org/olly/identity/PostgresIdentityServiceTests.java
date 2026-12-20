package io.github.olly_org.olly.identity;

import io.github.olly_org.olly.TestcontainersConfiguration;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
class PostgresIdentityServiceTests extends AbstractIdentityServiceTests {}
