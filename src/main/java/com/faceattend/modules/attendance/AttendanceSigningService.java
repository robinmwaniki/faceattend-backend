package com.faceattend.modules.attendance;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class AttendanceSigningService {
  private static final Duration MAX_ASSERTION_AGE = Duration.ofSeconds(60);
  private static final Duration ALLOWED_FUTURE_SKEW = Duration.ofSeconds(30);
  private static final Set<String> ASSERTION_FIELDS =
      Set.of(
          "contractVersion",
          "requestId",
          "challengeId",
          "employeeReference",
          "modelVersion",
          "quality",
          "match",
          "liveness",
          "issuedAt",
          "expiresAt");

  private final ObjectMapper objectMapper;
  private final String challengePrivateKey;
  private final String challengeKeyId;
  private final String recognitionPublicKey;
  private final String recognitionKeyId;
  private final String allowedModelVersions;

  public AttendanceSigningService(
      ObjectMapper objectMapper,
      @Value("${faceattend.attendance.challenge.private-key:}") String challengePrivateKey,
      @Value("${faceattend.attendance.challenge.key-id:}") String challengeKeyId,
      @Value("${faceattend.attendance.recognition.public-key:}") String recognitionPublicKey,
      @Value("${faceattend.attendance.recognition.key-id:}") String recognitionKeyId,
      @Value("${faceattend.attendance.recognition.allowed-model-versions:}")
          String allowedModelVersions) {
    this.objectMapper = objectMapper;
    this.challengePrivateKey = challengePrivateKey;
    this.challengeKeyId = challengeKeyId;
    this.recognitionPublicKey = recognitionPublicKey;
    this.recognitionKeyId = recognitionKeyId;
    this.allowedModelVersions = allowedModelVersions;
  }

  public String signChallenge(
      UUID challengeId,
      UUID kioskId,
      UUID employeeId,
      AttendanceModels.AttendanceAction action,
      Instant issuedAt,
      Instant expiresAt) {
    if (isBlank(challengePrivateKey) || isBlank(challengeKeyId)) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Attendance challenge signing is not configured");
    }
    Map<String, Object> claims =
        Map.of(
            "iss", "faceattend-backend",
            "aud", "faceattend-recognition",
            "sub", employeeId.toString(),
            "jti", challengeId.toString(),
            "kiosk", kioskId.toString(),
            "action", action.name(),
            "iat", issuedAt.getEpochSecond(),
            "exp", expiresAt.getEpochSecond(),
            "ver", "1");
    try {
      return sign(claims, challengePrivateKey, challengeKeyId);
    } catch (RuntimeException exception) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Attendance challenge signing is unavailable");
    }
  }

  public VerifiedRecognitionAssertion verifyRecognitionAssertion(String compactJws) {
    if (isBlank(recognitionPublicKey)
        || isBlank(recognitionKeyId)
        || isBlank(allowedModelVersions)) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Recognition assertion verification is not configured");
    }
    PublicKey verificationKey;
    try {
      verificationKey = decodePublicKey(recognitionPublicKey);
    } catch (Exception exception) {
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Recognition assertion verification key is invalid");
    }
    try {
      String[] parts = compactJws.split("\\.", -1);
      if (parts.length != 3 || parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) {
        throw invalidAssertion();
      }
      JsonNode header = objectMapper.readTree(Base64.getUrlDecoder().decode(parts[0]));
      if (!"EdDSA".equals(header.path("alg").asText())
          || !"JWT".equals(header.path("typ").asText())
          || !recognitionKeyId.equals(header.path("kid").asText())) {
        throw invalidAssertion();
      }
      Set<String> headerFields = new HashSet<>();
      headerFields.addAll(propertyNames(header));
      if (!headerFields.equals(Set.of("alg", "typ", "kid"))) {
        throw invalidAssertion();
      }

      String signingInput = parts[0] + "." + parts[1];
      Signature verifier = Signature.getInstance("Ed25519");
      verifier.initVerify(verificationKey);
      verifier.update(signingInput.getBytes(StandardCharsets.US_ASCII));
      if (!verifier.verify(Base64.getUrlDecoder().decode(parts[2]))) {
        throw invalidAssertion();
      }

      JsonNode payload = objectMapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
      for (String field : ASSERTION_FIELDS) {
        if (!payload.path(field).isTextual()) {
          throw invalidAssertion();
        }
      }
      Set<String> payloadFields = new HashSet<>();
      payloadFields.addAll(propertyNames(payload));
      if (!payloadFields.equals(ASSERTION_FIELDS)
          || !"1".equals(payload.path("contractVersion").asText())
          || !"MATCH".equals(payload.path("match").asText())
          || !"PASS".equals(payload.path("quality").asText())
          || !"PASS".equals(payload.path("liveness").asText())) {
        throw invalidAssertion();
      }

      UUID requestId = UUID.fromString(payload.path("requestId").asText());
      UUID challengeId = UUID.fromString(payload.path("challengeId").asText());
      UUID employeeReference = UUID.fromString(payload.path("employeeReference").asText());
      String modelVersion = payload.path("modelVersion").asText();
      if (modelVersion.isBlank()
          || !modelVersion.equals(modelVersion.trim())
          || modelVersion.length() > 64
          || java.util.Arrays.stream(allowedModelVersions.split(","))
                  .map(String::trim)
                  .noneMatch(modelVersion::equals)) {
        throw invalidAssertion();
      }

      String issuedAtValue = payload.path("issuedAt").asText();
      String expiresAtValue = payload.path("expiresAt").asText();
      if (!issuedAtValue.endsWith("Z") || !expiresAtValue.endsWith("Z")) {
        throw invalidAssertion();
      }
      Instant issuedAt = Instant.parse(issuedAtValue);
      Instant expiresAt = Instant.parse(expiresAtValue);
      Instant now = Instant.now();
      if (!expiresAt.isAfter(issuedAt)
          || expiresAt.isAfter(issuedAt.plus(MAX_ASSERTION_AGE))
          || issuedAt.isAfter(now.plus(ALLOWED_FUTURE_SKEW))
          || !expiresAt.isAfter(now)) {
        throw invalidAssertion();
      }

      return new VerifiedRecognitionAssertion(
          requestId, challengeId, employeeReference, modelVersion, issuedAt, expiresAt);
    } catch (ResponseStatusException exception) {
      throw exception;
    } catch (Exception exception) {
      throw invalidAssertion();
    }
  }

  private static Set<String> propertyNames(JsonNode node) {
    if (!(node instanceof ObjectNode objectNode)) {
      return Set.of();
    }
    Set<String> names = new HashSet<>();
    objectNode.properties().forEach(property -> names.add(property.getKey()));
    return names;
  }

  private String sign(Map<String, Object> claims, String encodedPrivateKey, String keyId) {
    try {
      String header =
          objectMapper.writeValueAsString(Map.of("alg", "EdDSA", "typ", "JWT", "kid", keyId));
      String payload = objectMapper.writeValueAsString(claims);
      String encodedHeader = encode(header.getBytes(StandardCharsets.UTF_8));
      String encodedPayload = encode(payload.getBytes(StandardCharsets.UTF_8));
      String signingInput = encodedHeader + "." + encodedPayload;
      Signature signer = Signature.getInstance("Ed25519");
      signer.initSign(decodePrivateKey(encodedPrivateKey));
      signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
      return signingInput + "." + encode(signer.sign());
    } catch (Exception exception) {
      throw new IllegalStateException("Unable to sign attendance challenge", exception);
    }
  }

  private static PrivateKey decodePrivateKey(String value) throws Exception {
    byte[] bytes = Base64.getDecoder().decode(value);
    return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(bytes));
  }

  private static PublicKey decodePublicKey(String value) throws Exception {
    byte[] bytes = Base64.getDecoder().decode(value);
    return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(bytes));
  }

  private static String encode(byte[] value) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }

  private static ResponseStatusException invalidAssertion() {
    return new ResponseStatusException(
        HttpStatus.UNPROCESSABLE_ENTITY, "Recognition assertion is invalid or untrusted");
  }

  public record VerifiedRecognitionAssertion(
      UUID requestId,
      UUID challengeId,
      UUID employeeReference,
      String modelVersion,
      Instant issuedAt,
      Instant expiresAt) {}
}
