package com.faceattend.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.faceattend.modules.kiosks.KioskModels;
import com.faceattend.modules.kiosks.KioskSessionController;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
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

  @Test
  void kioskEnrollmentOpenApiKeepsAuthorizationAndCredentialBoundariesExplicit() throws Exception {
    Map<?, ?> document;
    try (InputStream input = Files.newInputStream(Path.of("docs/api/openapi.yaml"))) {
      document = (Map<?, ?>) new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
    }
    Map<?, ?> paths = (Map<?, ?>) document.get("paths");

    Map<?, ?> initiatePath =
        (Map<?, ?>) paths.get("/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations");
    Map<?, ?> initiate = (Map<?, ?>) initiatePath.get("post");
    Map<?, ?> initiateResponses = (Map<?, ?>) initiate.get("responses");
    Map<?, ?> created = (Map<?, ?>) initiateResponses.get("201");
    Map<?, ?> createdContent = (Map<?, ?>) created.get("content");
    Map<?, ?> createdJson = (Map<?, ?>) createdContent.get("application/json");
    Map<?, ?> authorizationSchema =
        (Map<?, ?>)
            resolveReference(
                document, ((Map<?, ?>) createdJson.get("schema")).get("$ref").toString());
    assertThat(strings(authorizationSchema.get("required")))
        .contains("authorizationId", "kioskId", "authorization", "expiresAt");
    Map<?, ?> authorizationProperties = (Map<?, ?>) authorizationSchema.get("properties");
    assertThat(strings(authorizationProperties.keySet()))
        .contains("authorizationId", "kioskId", "authorization", "expiresAt")
        .doesNotContain("secret", "credentialId");
    Map<?, ?> authorizationValue = (Map<?, ?>) authorizationProperties.get("authorization");
    assertThat(authorizationValue.get("minLength")).isEqualTo(43);
    assertThat(authorizationValue.get("maxLength")).isEqualTo(43);

    Map<?, ?> revokePath =
        (Map<?, ?>)
            paths.get(
                "/api/v1/admin/kiosks/{kioskId}/enrollment-authorizations/{authorizationId}/revoke");
    assertThat(((Map<?, ?>) revokePath.get("post")).get("operationId"))
        .isEqualTo("revokeKioskEnrollmentAuthorization");

    Map<?, ?> redeemPath = (Map<?, ?>) paths.get("/api/v1/kiosk/enrollment/{kioskId}/redeem");
    Map<?, ?> redeem = (Map<?, ?>) redeemPath.get("post");
    assertThat(redeem.get("security")).isEqualTo(java.util.List.of());
    Map<?, ?> requestBody = (Map<?, ?>) redeem.get("requestBody");
    assertThat(requestBody.get("required")).isEqualTo(Boolean.TRUE);
    Map<?, ?> requestContent = (Map<?, ?>) requestBody.get("content");
    Map<?, ?> requestJson = (Map<?, ?>) requestContent.get("application/json");
    Map<?, ?> redemptionRequest =
        (Map<?, ?>)
            resolveReference(
                document, ((Map<?, ?>) requestJson.get("schema")).get("$ref").toString());
    assertThat(strings(redemptionRequest.get("required"))).contains("deviceId", "authorization");
    Map<?, ?> redemptionProperties = (Map<?, ?>) redemptionRequest.get("properties");
    assertThat(strings(redemptionProperties.keySet())).contains("deviceId", "authorization");
    assertThat(((Map<?, ?>) redemptionProperties.get("authorization")).get("pattern"))
        .isEqualTo("^[A-Za-z0-9_-]{43}$");

    Map<?, ?> redeemResponses = (Map<?, ?>) redeem.get("responses");
    Map<?, ?> redeemed = (Map<?, ?>) redeemResponses.get("200");
    Map<?, ?> redeemedContent = (Map<?, ?>) redeemed.get("content");
    Map<?, ?> redeemedJson = (Map<?, ?>) redeemedContent.get("application/json");
    Map<?, ?> credentialSchema =
        (Map<?, ?>)
            resolveReference(
                document, ((Map<?, ?>) redeemedJson.get("schema")).get("$ref").toString());
    assertThat(strings(credentialSchema.get("required")))
        .contains("credentialId", "secret", "issuedAt");
  }

  @Test
  void kioskRuntimeOpenApiMatchesControllerAndDtoContracts() throws Exception {
    Map<?, ?> document;
    try (InputStream input = Files.newInputStream(Path.of("docs/api/openapi.yaml"))) {
      document = (Map<?, ?>) new Yaml(new SafeConstructor(new LoaderOptions())).load(input);
    }
    Map<?, ?> paths = (Map<?, ?>) document.get("paths");

    Map<?, ?> sessionPath = (Map<?, ?>) paths.get("/api/v1/kiosk/session");
    Map<?, ?> sessionOperation = (Map<?, ?>) sessionPath.get("get");
    assertThat(sessionOperation.get("operationId")).isEqualTo("verifyKioskSession");
    assertThat(sessionOperation.get("security")).isEqualTo(java.util.List.of());
    assertThat(requiredKioskHeaders(sessionOperation))
        .containsExactlyInAnyOrder(
            "X-Kiosk-Device-ID",
            "X-Kiosk-Credential-ID",
            "X-Kiosk-Secret",
            "X-Kiosk-Timestamp",
            "X-Kiosk-Nonce");
    Map<?, ?> sessionSchema = responseSchema(document, sessionOperation, "200");
    assertThat(propertyNames(sessionSchema))
        .containsExactlyInAnyOrderElementsOf(
            recordComponentNames(KioskSessionController.KioskSession.class));
    assertThat(strings(sessionSchema.get("required")))
        .containsExactlyInAnyOrder("kioskId", "deviceId");

    Map<?, ?> heartbeatPath = (Map<?, ?>) paths.get("/api/v1/kiosk/heartbeat");
    Map<?, ?> heartbeatOperation = (Map<?, ?>) heartbeatPath.get("post");
    assertThat(heartbeatOperation.get("operationId")).isEqualTo("recordKioskHeartbeat");
    assertThat(heartbeatOperation.get("security")).isEqualTo(java.util.List.of());
    assertThat(requiredKioskHeaders(heartbeatOperation))
        .containsExactlyInAnyOrder(
            "X-Kiosk-Device-ID",
            "X-Kiosk-Credential-ID",
            "X-Kiosk-Secret",
            "X-Kiosk-Timestamp",
            "X-Kiosk-Nonce");

    Map<?, ?> requestBody = (Map<?, ?>) heartbeatOperation.get("requestBody");
    assertThat(requestBody.get("required")).isEqualTo(Boolean.FALSE);
    Map<?, ?> requestContent = (Map<?, ?>) requestBody.get("content");
    Map<?, ?> requestJson = (Map<?, ?>) requestContent.get("application/json");
    Map<?, ?> heartbeatRequestSchema =
        (Map<?, ?>)
            resolveReference(
                document, ((Map<?, ?>) requestJson.get("schema")).get("$ref").toString());
    assertThat(propertyNames(heartbeatRequestSchema))
        .containsExactlyInAnyOrderElementsOf(
            recordComponentNames(KioskModels.HeartbeatRequest.class));
    Map<?, ?> softwareVersionRequest =
        (Map<?, ?>) ((Map<?, ?>) heartbeatRequestSchema.get("properties")).get("softwareVersion");
    assertThat(strings(softwareVersionRequest.get("type")))
        .containsExactlyInAnyOrder("string", "null");
    assertThat(softwareVersionRequest.get("maxLength")).isEqualTo(100);
    var softwareVersionField =
        KioskModels.HeartbeatRequest.class.getDeclaredField("softwareVersion");
    assertThat(softwareVersionField.getAnnotation(jakarta.validation.constraints.Size.class).max())
        .isEqualTo(100);
    assertThat(
            softwareVersionField
                .getAnnotation(jakarta.validation.constraints.Pattern.class)
                .regexp())
        .isEqualTo(softwareVersionRequest.get("pattern"));

    Map<?, ?> heartbeatResponseSchema = responseSchema(document, heartbeatOperation, "200");
    assertThat(propertyNames(heartbeatResponseSchema))
        .containsExactlyInAnyOrderElementsOf(
            recordComponentNames(KioskModels.HeartbeatResponse.class));
    assertThat(strings(heartbeatResponseSchema.get("required")))
        .containsExactlyInAnyOrder("kioskId", "lastSeenAt");
    Map<?, ?> softwareVersionResponse =
        (Map<?, ?>) ((Map<?, ?>) heartbeatResponseSchema.get("properties")).get("softwareVersion");
    assertThat(strings(softwareVersionResponse.get("type")))
        .containsExactlyInAnyOrder("string", "null");
    assertThat(softwareVersionResponse.get("maxLength")).isEqualTo(100);
  }

  private static Set<String> requiredKioskHeaders(Map<?, ?> operation) {
    Set<String> names = new HashSet<>();
    for (Object value : (Iterable<?>) operation.get("parameters")) {
      Map<?, ?> parameter = (Map<?, ?>) value;
      if ("header".equals(parameter.get("in"))
          && Boolean.TRUE.equals(parameter.get("required"))) {
        names.add(parameter.get("name").toString());
      }
    }
    return names;
  }

  private static Map<?, ?> responseSchema(
      Map<?, ?> document, Map<?, ?> operation, String status) {
    Map<?, ?> responses = (Map<?, ?>) operation.get("responses");
    Map<?, ?> response = (Map<?, ?>) responses.get(status);
    Map<?, ?> content = (Map<?, ?>) response.get("content");
    Map<?, ?> json = (Map<?, ?>) content.get("application/json");
    return (Map<?, ?>)
        resolveReference(document, ((Map<?, ?>) json.get("schema")).get("$ref").toString());
  }

  private static Set<String> propertyNames(Map<?, ?> schema) {
    return strings(((Map<?, ?>) schema.get("properties")).keySet());
  }

  private static Set<String> recordComponentNames(Class<?> recordType) {
    Set<String> names = new HashSet<>();
    Arrays.stream(recordType.getRecordComponents())
        .forEach(component -> names.add(component.getName()));
    return names;
  }

  private static Set<String> strings(Object values) {
    Set<String> result = new HashSet<>();
    ((Iterable<?>) values).forEach(value -> result.add(value.toString()));
    return result;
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
