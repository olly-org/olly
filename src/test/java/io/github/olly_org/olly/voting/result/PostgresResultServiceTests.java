package io.github.olly_org.olly.voting.result;

import io.github.olly_org.olly.TestcontainersConfiguration;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
class PostgresResultServiceTests extends AbstractResultServiceTests {}
