package com.faceattend.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;

class DataSourceUrlConfigurationTest {
    private static final String DATA_SOURCE_URL =
            "${DB_URL:jdbc:${DATABASE_URL:postgresql://localhost:5432/faceattend}}";

    @Test
    void prefixesRenderPostgresConnectionStringWithJdbcScheme() {
        MutablePropertySources sources = new MutablePropertySources();
        sources.addFirst(
                new MapPropertySource(
                        "render",
                        Map.of(
                                "DATABASE_URL",
                                "postgresql://staging-user:secret@db.internal:5432/faceattend_staging")));

        PropertySourcesPropertyResolver resolver = new PropertySourcesPropertyResolver(sources);

        assertEquals(
                "jdbc:postgresql://staging-user:secret@db.internal:5432/faceattend_staging",
                resolver.resolveRequiredPlaceholders(DATA_SOURCE_URL));
    }

    @Test
    void retainsLocalDatabaseFallbackWhenNoRenderUrlIsConfigured() {
        PropertySourcesPropertyResolver resolver =
                new PropertySourcesPropertyResolver(new MutablePropertySources());

        assertEquals(
                "jdbc:postgresql://localhost:5432/faceattend",
                resolver.resolveRequiredPlaceholders(DATA_SOURCE_URL));
    }
}
