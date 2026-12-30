package com.faceattend.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;

class DataSourceUrlConfigurationTest {
  private static final String DATA_SOURCE_URL =
      "${DB_URL:jdbc:postgresql://${DB_HOST:localhost}:${DB_PORT:5432}/${DB_NAME:faceattend}}";

  @Test
  void buildsJdbcUrlFromRenderPostgresConnectionProperties() {
    MutablePropertySources sources = new MutablePropertySources();
    sources.addFirst(
        new MapPropertySource(
            "render",
            Map.of(
                "DB_HOST", "dpg-staging.internal",
                "DB_PORT", "5432",
                "DB_NAME", "faceattend_staging")));

    PropertySourcesPropertyResolver resolver = new PropertySourcesPropertyResolver(sources);

    assertEquals(
        "jdbc:postgresql://dpg-staging.internal:5432/faceattend_staging",
        resolver.resolveRequiredPlaceholders(DATA_SOURCE_URL));
  }

  @Test
  void retainsLocalDatabaseFallbackWhenNoRenderPropertiesAreConfigured() {
    PropertySourcesPropertyResolver resolver =
        new PropertySourcesPropertyResolver(new MutablePropertySources());

    assertEquals(
        "jdbc:postgresql://localhost:5432/faceattend",
        resolver.resolveRequiredPlaceholders(DATA_SOURCE_URL));
  }
}
