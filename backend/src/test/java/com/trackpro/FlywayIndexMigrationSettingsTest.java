package com.trackpro;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.flyway.autoconfigure.FlywayProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

class FlywayIndexMigrationSettingsTest {
  @Test
  void concurrentIndexMigrationUsesSessionLocksAndNoTransaction() throws Exception {
    var environment = new StandardEnvironment();
    for (var source :
        new YamlPropertySourceLoader()
            .load("application", new ClassPathResource("application.yml"))) {
      environment.getPropertySources().addFirst(source);
    }
    var settings =
        Binder.get(environment).bind("spring.flyway", Bindable.of(FlywayProperties.class)).get();
    assertThat(settings.getPostgresql().getTransactionalLock()).isFalse();
    var migration = new Properties();
    try (var input =
        new ClassPathResource("db/migration/V29__telemetry_latest_received_indexes.sql.conf")
            .getInputStream()) {
      migration.load(input);
    }
    assertThat(migration.getProperty("executeInTransaction")).isEqualTo("false");
  }
}
