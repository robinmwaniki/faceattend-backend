package com.faceattend.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

class OpenApiContractTests {
  private static final Set<String> HTTP_METHODS =
      Set.of("get", "post", "put", "patch", "delete", "options", "head", "trace");

  @Test
  void openApiParsesHasUniqueOperationsAndResolvesEveryLocalReference() throws Exception {
    Path specification = Path.of("docs/api/openapi.yaml");
    assertThat(Files.exists(specification)).isTrue();

    Map<?, ?> document;
    try (InputStream input = Files.newInputStream(specification)) {
      Object parsed = new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
      assertThat(parsed).isInstanceOf(Map.class);
      document = (Map<?, ?>) parsed;
    }

    assertThat(document.get("openapi").toString()).startsWith("3.1.");
    Map<?, ?> paths = (Map<?, ?>) document.get("paths");
    assertThat(paths).isNotEmpty();
    assertThat(
            paths
                .keySet()
                .containsAll(
                    Set.of(
                        "/api/v1/employees",
                        "/api/v1/departments",
                        "/api/v1/kiosk/attendance-challenges",
                        "/api/v1/kiosk/attendance-events",
                        "/api/v1/me/notification-preferences/email",
                        "/api/v1/admin/shift-schedules",
                        "/api/v1/admin/company-holidays",
                        "/api/v1/me/attendance-sessions",
                        "/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations",
                        "/api/v1/kiosk/enrollment/{kioskId}/redeem")))
        .isTrue();

    Set<String> operationIds = new HashSet<>();
    for (Object pathValue : paths.values()) {
      if (!(pathValue instanceof Map<?, ?> pathItem)) {
        continue;
      }
      for (String method : HTTP_METHODS) {
        Object operationValue = pathItem.get(method);
        if (operationValue == null) {
          continue;
        }
        assertThat(operationValue).isInstanceOf(Map.class);
        Map<?, ?> operation = (Map<?, ?>) operationValue;
        assertThat(operation.get("operationId")).isInstanceOf(String.class);
        assertThat(operationIds.add(operation.get("operationId").toString())).isTrue();
        assertThat(operation.get("responses")).isInstanceOf(Map.class);
        Map<?, ?> responses = (Map<?, ?>) operation.get("responses");
        for (Map.Entry<?, ?> responseEntry : responses.entrySet()) {
          if (!responseEntry.getKey().toString().matches("[0-9]{3}")) {
            continue;
          }
          Object responseValue = responseEntry.getValue();
          if (responseValue instanceof Map<?, ?> responseMap
              && responseMap.get("$ref") instanceof String reference) {
            responseValue = resolveReference(document, reference);
          }
          assertThat(responseValue).isInstanceOf(Map.class);
          Map<?, ?> responseMap = (Map<?, ?>) responseValue;
          assertThat(responseMap.get("headers")).isInstanceOf(Map.class);
          assertThat(((Map<?, ?>) responseMap.get("headers")).containsKey("X-Correlation-ID"))
              .isTrue();
        }
      }
    }

    Set<String> references = new HashSet<>();
    collectReferences(document, references);
    for (String reference : references) {
      assertThat(reference).startsWith("#/");
      assertThat(resolveReference(document, reference)).isNotNull();
    }
  }

  private static void collectReferences(Object value, Set<String> references) {
    if (value instanceof Map<?, ?> map) {
      Object reference = map.get("$ref");
      if (reference instanceof String referenceValue) {
        references.add(referenceValue);
      }
      map.values().forEach(child -> collectReferences(child, references));
    } else if (value instanceof Iterable<?> values) {
      values.forEach(child -> collectReferences(child, references));
    }
  }

  private static Object resolveReference(Map<?, ?> document, String reference) {
    Object current = document;
    for (String segment : reference.substring(2).split("/")) {
      String key = segment.replace("~1", "/").replace("~0", "~");
      if (!(current instanceof Map<?, ?> map)) {
        return null;
      }
      current = map.get(key);
    }
    return current;
  }
}
