package com.rfkj.huntingserver.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationInitializer;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class FlywayAutoConfigurationTest {
    @Test
    void initializesFlywayFromTheApplicationClasspath() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        FlywayAutoConfiguration.class))
                .withPropertyValues("spring.datasource.url=jdbc:h2:mem:flyway-autoconfiguration",
                        "spring.datasource.username=sa", "spring.datasource.password=",
                        "spring.flyway.locations=classpath:empty-migrations")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(Flyway.class);
                    assertThat(context).hasSingleBean(FlywayMigrationInitializer.class);
                    assertThat(context.getBean(Flyway.class).info().all()).isEmpty();
                });
    }
}
