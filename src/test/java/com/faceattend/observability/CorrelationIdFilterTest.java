package com.faceattend.observability;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {
  private final CorrelationIdFilter filter = new CorrelationIdFilter();

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  @Test
  void alwaysGeneratesServerCorrelationIdAndRestoresPreviousMdcValue() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/kiosk/session");
    MockHttpServletResponse response = new MockHttpServletResponse();
    request.addHeader(CorrelationIdFilter.HEADER_NAME, "trace-2026.12:attendance-1");
    MDC.put(CorrelationIdFilter.MDC_KEY, "parent-correlation");
    AtomicReference<String> observed = new AtomicReference<>();

    filter.doFilter(
        request,
        response,
        (servletRequest, servletResponse) ->
            observed.set(MDC.get(CorrelationIdFilter.MDC_KEY)));

    String responseId = response.getHeader(CorrelationIdFilter.HEADER_NAME);
    assertThat(UUID.fromString(responseId)).isNotNull();
    assertThat(observed.get()).isEqualTo(responseId);
    assertThat(responseId).isNotEqualTo("trace-2026.12:attendance-1");
    assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isEqualTo("parent-correlation");
  }

  @Test
  void replacesMissingOrUnsafeCorrelationIdsWithServerGeneratedUuids() throws Exception {
    for (String supplied : new String[] {null, "bad value\r\nInjected"}) {
      MockHttpServletRequest request =
          new MockHttpServletRequest("GET", "/api/v1/kiosk/session");
      MockHttpServletResponse response = new MockHttpServletResponse();
      if (supplied != null) {
        request.addHeader(CorrelationIdFilter.HEADER_NAME, supplied);
      }
      AtomicReference<String> observed = new AtomicReference<>();

      filter.doFilter(
          request,
          response,
          (servletRequest, servletResponse) ->
              observed.set(MDC.get(CorrelationIdFilter.MDC_KEY)));

      String responseId = response.getHeader(CorrelationIdFilter.HEADER_NAME);
      assertThat(UUID.fromString(responseId)).isNotNull();
      assertThat(observed.get()).isEqualTo(responseId);
      assertThat(responseId).isNotEqualTo(supplied);
    }
  }
}
