package com.faceattend.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class LiquibaseMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:17.6-alpine")
                    .withDatabaseName("faceattend_test")
                    .withUsername("faceattend_test")
                    .withPassword("test-only-password");

    @DynamicPropertySource
    static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void appliesBaselineExactlyOnceToAnEmptyDatabase() {
        Integer executedChangesets =
                jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM databasechangelog WHERE exectype = 'EXECUTED'",
                        Integer.class);
        String migratedTable =
                jdbcTemplate.queryForObject(
                        "SELECT to_regclass('public.platform_metadata')::text", String.class);

        assertThat(executedChangesets).isEqualTo(1);
        assertThat(migratedTable).isEqualTo("platform_metadata");
    }

    @Test
    void baselineUsesUuidAndTimezoneAwareTimestamps() {
        String idType =
                jdbcTemplate.queryForObject(
                        """
                        SELECT data_type
                        FROM information_schema.columns
                        WHERE table_schema = 'public'
                          AND table_name = 'platform_metadata'
                          AND column_name = 'id'
                        """,
                        String.class);
        String createdAtType =
                jdbcTemplate.queryForObject(
                        """
                        SELECT data_type
                        FROM information_schema.columns
                        WHERE table_schema = 'public'
                          AND table_name = 'platform_metadata'
                          AND column_name = 'created_at'
                        """,
                        String.class);

        assertThat(idType).isEqualTo("uuid");
        assertThat(createdAtType).isEqualTo("timestamp with time zone");
    }

    @Test
    void baselineCreatesExpectedDatabaseConstraints() {
        Integer constraintCount =
                jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM pg_constraint
                        WHERE conrelid = 'public.platform_metadata'::regclass
                          AND conname IN (
                            'uq_platform_metadata_key',
                            'ck_platform_metadata_key_not_blank'
                          )
                        """,
                        Integer.class);

        assertThat(constraintCount).isEqualTo(2);
    }
}
