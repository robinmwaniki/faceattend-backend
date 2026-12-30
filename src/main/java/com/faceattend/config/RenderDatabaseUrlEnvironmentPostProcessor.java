package com.faceattend.config;

import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Maps Render's PostgreSQL connection URI into the discrete properties used by
 * the PostgreSQL JDBC driver. Render connection strings are URI-form, not JDBC
 * URLs, and must not be prefixed with "jdbc:" as a whole.
 */
public final class RenderDatabaseUrlEnvironmentPostProcessor
    implements EnvironmentPostProcessor {

  private static final String DATABASE_URL = "DATABASE_URL";
  private static final String PROPERTY_SOURCE_NAME = "renderDatabaseConnection";

  @Override
  public void postProcessEnvironment(
      ConfigurableEnvironment environment, SpringApplication application) {
    if (environment.containsProperty("DB_HOST")) {
      return;
    }

    String databaseUrl = environment.getProperty(DATABASE_URL);
    if (databaseUrl == null || databaseUrl.isBlank()) {
      return;
    }

    environment.getPropertySources().addFirst(
        new MapPropertySource(PROPERTY_SOURCE_NAME, parseDatabaseUrl(databaseUrl)));
  }

  static Map<String, Object> parseDatabaseUrl(String databaseUrl) {
    try {
      URI uri = URI.create(databaseUrl);
      String scheme = uri.getScheme();
      if (!"postgres".equalsIgnoreCase(scheme)
          && !"postgresql".equalsIgnoreCase(scheme)) {
        throw new IllegalArgumentException("Unsupported PostgreSQL connection URI scheme");
      }

      String host = uri.getHost();
      String path = uri.getPath();
      String userInfo = uri.getUserInfo();
      if (host == null || host.isBlank() || path == null || path.length() < 2
          || userInfo == null || userInfo.isBlank()) {
        throw new IllegalArgumentException("Incomplete PostgreSQL connection URI");
      }

      int separator = userInfo.indexOf(':');
      if (separator <= 0 || separator == userInfo.length() - 1) {
        throw new IllegalArgumentException("PostgreSQL connection URI has no username/password pair");
      }

      String database = path.substring(1);
      if (database.contains("/")) {
        throw new IllegalArgumentException("PostgreSQL database name is invalid");
      }

      Map<String, Object> properties = new LinkedHashMap<>();
      properties.put("DB_HOST", host);
      properties.put("DB_PORT", uri.getPort() < 0 ? "5432" : Integer.toString(uri.getPort()));
      properties.put("DB_NAME", database);
      properties.put("DB_USERNAME", userInfo.substring(0, separator));
      properties.put("DB_PASSWORD", userInfo.substring(separator + 1));
      return properties;
    } catch (RuntimeException exception) {
      // Do not include the connection URI in the exception; it contains credentials.
      throw new IllegalStateException(
          "DATABASE_URL must be a valid PostgreSQL connection URI.", exception);
    }
  }
}
