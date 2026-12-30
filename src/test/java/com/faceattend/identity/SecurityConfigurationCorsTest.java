package com.faceattend.identity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

class SecurityConfigurationCorsTest {
  @Test
  void allowsConfiguredStagingOriginAndRejectsUnlistedOrigins() {
    CorsConfigurationSource source =
        new SecurityConfiguration()
            .corsConfigurationSource("https://faceattend-staging-frontend.onrender.com");

    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRequestURI("/api/v1/auth/login");
    request.addHeader("Origin", "https://faceattend-staging-frontend.onrender.com");

    CorsConfiguration configuration = source.getCorsConfiguration(request);

    assertThat(configuration).isNotNull();
    assertThat(configuration.checkOrigin("https://faceattend-staging-frontend.onrender.com"))
        .isEqualTo("https://faceattend-staging-frontend.onrender.com");
    assertThat(configuration.checkOrigin("https://untrusted.example")).isNull();
    assertThat(configuration.getAllowedOrigins())
        .containsExactly("https://faceattend-staging-frontend.onrender.com");
    assertThat(configuration.getAllowedHeaders())
        .contains("X-Kiosk-Device-ID", "X-Kiosk-Credential-ID", "X-Kiosk-Secret");
    assertThat(configuration.getAllowCredentials()).isTrue();
  }
}
