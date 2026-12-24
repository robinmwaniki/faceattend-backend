package com.faceattend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class FaceAttendApplicationTests {

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_app_test")
          .withUsername("faceattend_test")
          .withPassword("test-only-password");

  @DynamicPropertySource
  static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private MockMvc mockMvc;

  @Test
  void applicationContextStarts() {
    // A successful context load is the application startup smoke test.
  }

  @Test
  void livenessEndpointIsAvailable() throws Exception {
    mockMvc
        .perform(get("/actuator/health/liveness"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }

  @Test
  void readinessEndpointIsAvailable() throws Exception {
    mockMvc
        .perform(get("/actuator/health/readiness"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }

  @Test
  void kioskFleetMetricsRequireAuthentication() throws Exception {
    mockMvc
        .perform(get("/actuator/metrics/faceattend.kiosks.active"))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void responsesIncludeGeneratedCorrelationId() throws Exception {
    mockMvc
        .perform(get("/actuator/health"))
        .andExpect(status().isOk())
        .andExpect(header().exists("X-Correlation-ID"))
        .andExpect(
            result -> {
              String correlationId = result.getResponse().getHeader("X-Correlation-ID");
              UUID.fromString(correlationId);
            });
  }

  @Test
  void callerSuppliedCorrelationIdIsNotTrusted() throws Exception {
    String callerSupplied = "caller supplied correlation id";
    mockMvc
        .perform(get("/actuator/health").header("X-Correlation-ID", callerSupplied.toString()))
        .andExpect(status().isOk())
        .andExpect(header().exists("X-Correlation-ID"))
        .andExpect(
            result -> {
              String correlationId = result.getResponse().getHeader("X-Correlation-ID");
              UUID.fromString(correlationId);
              org.junit.jupiter.api.Assertions.assertNotEquals(callerSupplied, correlationId);
            });
  }
}
