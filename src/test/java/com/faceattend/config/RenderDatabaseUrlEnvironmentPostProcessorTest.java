package com.faceattend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

class RenderDatabaseUrlEnvironmentPostProcessorTest {

  private final RenderDatabaseUrlEnvironmentPostProcessor processor =
      new RenderDatabaseUrlEnvironmentPostProcessor();

  @Test
  void mapsRenderPostgresUriIntoDiscreteJdbcProperties() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty(
                "DATABASE_URL",
                "postgresql://staging-user:secret%40value@db.internal:5432/faceattend_staging");

    processor.postProcessEnvironment(environment, null);

    assertThat(environment.getProperty("DB_HOST")).isEqualTo("db.internal");
    assertThat(environment.getProperty("DB_PORT")).isEqualTo("5432");
    assertThat(environment.getProperty("DB_NAME")).isEqualTo("faceattend_staging");
    assertThat(environment.getProperty("DB_USERNAME")).isEqualTo("staging-user");
    assertThat(environment.getProperty("DB_PASSWORD")).isEqualTo("secret@value");
  }

  @Test
  void defaultsPostgresPortWhenRenderUriOmitsIt() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("DATABASE_URL", "postgres://staging-user:secret@db.internal/faceattend");

    processor.postProcessEnvironment(environment, null);

    assertThat(environment.getProperty("DB_PORT")).isEqualTo("5432");
  }

  @Test
  void doesNotOverrideExplicitDatabaseHostConfiguration() {
    MockEnvironment environment =
        new MockEnvironment()
            .withProperty("DATABASE_URL", "postgres://ignored:ignored@db.internal/faceattend")
            .withProperty("DB_HOST", "explicit.internal");

    processor.postProcessEnvironment(environment, null);

    assertThat(environment.getProperty("DB_HOST")).isEqualTo("explicit.internal");
    assertThat(environment.getProperty("DB_USERNAME")).isNull();
  }

  @Test
  void rejectsMalformedUrisWithoutEchoingCredentials() {
    String invalidUrl = "postgresql://staging-user:top-secret@/missing-host";

    assertThatThrownBy(() -> RenderDatabaseUrlEnvironmentPostProcessor.parseDatabaseUrl(invalidUrl))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("DATABASE_URL must be a valid PostgreSQL connection URI.")
        .hasNoSuppressedExceptions();
  }
}
