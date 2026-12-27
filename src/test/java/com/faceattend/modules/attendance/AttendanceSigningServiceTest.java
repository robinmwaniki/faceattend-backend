package com.faceattend.modules.attendance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class AttendanceSigningServiceTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private KeyPair challengeKeys;
  private KeyPair recognitionKeys;
  private AttendanceSigningService signingService;

  @BeforeEach
  void setUp() throws Exception {
    challengeKeys = keyPair();
    recognitionKeys = keyPair();
    signingService =
        new AttendanceSigningService(
            mapper,
            Base64.getEncoder().encodeToString(challengeKeys.getPrivate().getEncoded()),
            "backend-test-key",
            Base64.getEncoder().encodeToString(recognitionKeys.getPublic().getEncoded()),
            "recognition-test-key",
            "approved-model-v1");
  }

  @Test
  void signsBackendChallengeWithPinnedEdDsaKeyAndBoundClaims() throws Exception {
    UUID challengeId = UUID.randomUUID();
    UUID kioskId = UUID.randomUUID();
    UUID employeeId = UUID.randomUUID();
    Instant issuedAt = Instant.now();
    Instant expiresAt = issuedAt.plusSeconds(30);

    String token =
        signingService.signChallenge(
            challengeId,
            kioskId,
            employeeId,
            AttendanceModels.AttendanceAction.CHECK_IN,
            issuedAt,
            expiresAt);

    String[] parts = token.split("\\.");
    JsonNode header = mapper.readTree(Base64.getUrlDecoder().decode(parts[0]));
    JsonNode claims = mapper.readTree(Base64.getUrlDecoder().decode(parts[1]));
    Signature verifier = Signature.getInstance("Ed25519");
    verifier.initVerify(challengeKeys.getPublic());
    verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));

    assertThat(header.path("alg").asText()).isEqualTo("EdDSA");
    assertThat(header.path("kid").asText()).isEqualTo("backend-test-key");
    assertThat(verifier.verify(Base64.getUrlDecoder().decode(parts[2]))).isTrue();
    assertThat(claims.path("jti").asText()).isEqualTo(challengeId.toString());
    assertThat(claims.path("kiosk").asText()).isEqualTo(kioskId.toString());
    assertThat(claims.path("sub").asText()).isEqualTo(employeeId.toString());
    assertThat(claims.path("action").asText()).isEqualTo("CHECK_IN");
  }

  @Test
  void verifiesOnlySignedBoundedRecognitionAssertionsForApprovedModels() throws Exception {
    UUID requestId = UUID.randomUUID();
    UUID challengeId = UUID.randomUUID();
    UUID employeeReference = UUID.randomUUID();
    String assertion =
        recognitionAssertion(
            recognitionKeys,
            "recognition-test-key",
            requestId,
            challengeId,
            employeeReference,
            "approved-model-v1");

    AttendanceSigningService.VerifiedRecognitionAssertion verified =
        signingService.verifyRecognitionAssertion(assertion);

    assertThat(verified.requestId()).isEqualTo(requestId);
    assertThat(verified.challengeId()).isEqualTo(challengeId);
    assertThat(verified.employeeReference()).isEqualTo(employeeReference);
    assertThat(verified.modelVersion()).isEqualTo("approved-model-v1");
  }

  @Test
  void rejectsTamperedAssertionsAndUnapprovedModels() throws Exception {
    String valid =
        recognitionAssertion(
            recognitionKeys,
            "recognition-test-key",
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            "approved-model-v1");
    String[] tokenParts = valid.split("\\.");
    tokenParts[2] = (tokenParts[2].startsWith("A") ? "B" : "A") + tokenParts[2].substring(1);
    String tampered = String.join(".", tokenParts);

    assertThrows(
        ResponseStatusException.class, () -> signingService.verifyRecognitionAssertion(tampered));

    String unapproved =
        recognitionAssertion(
            recognitionKeys,
            "recognition-test-key",
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            "unapproved-model");
    assertThrows(
        ResponseStatusException.class, () -> signingService.verifyRecognitionAssertion(unapproved));
  }

  private String recognitionAssertion(
      KeyPair keys,
      String keyId,
      UUID requestId,
      UUID challengeId,
      UUID employeeReference,
      String modelVersion)
      throws Exception {
    Instant issuedAt = Instant.now().minusSeconds(1);
    Map<String, Object> payload =
        Map.of(
            "contractVersion",
            "1",
            "requestId",
            requestId.toString(),
            "challengeId",
            challengeId.toString(),
            "employeeReference",
            employeeReference.toString(),
            "modelVersion",
            modelVersion,
            "quality",
            "PASS",
            "match",
            "MATCH",
            "liveness",
            "PASS",
            "issuedAt",
            issuedAt.toString(),
            "expiresAt",
            issuedAt.plusSeconds(20).toString());
    String header = mapper.writeValueAsString(Map.of("alg", "EdDSA", "typ", "JWT", "kid", keyId));
    String encodedHeader = encode(header.getBytes(StandardCharsets.UTF_8));
    String encodedPayload = encode(mapper.writeValueAsBytes(payload));
    String input = encodedHeader + "." + encodedPayload;
    Signature signer = Signature.getInstance("Ed25519");
    signer.initSign(keys.getPrivate());
    signer.update(input.getBytes(StandardCharsets.US_ASCII));
    return input + "." + encode(signer.sign());
  }

  private static KeyPair keyPair() throws Exception {
    return KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
  }

  private static String encode(byte[] value) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
  }
}
