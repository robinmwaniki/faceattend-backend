package com.faceattend.modules.notifications;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("!test")
@ConditionalOnProperty(
    prefix = "faceattend.notifications.smtp", name = "enabled", havingValue = "true")
public class NotificationDeliveryWorker {
  private static final Logger LOGGER = LoggerFactory.getLogger(NotificationDeliveryWorker.class);
  private static final ZoneId NAIROBI = ZoneId.of("Africa/Nairobi");
  private static final DateTimeFormatter EMAIL_TIME =
      DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss", Locale.ENGLISH).withZone(NAIROBI);

  private final NotificationOutboxRepository outbox;
  private final JavaMailSender mailSender;
  private final ObjectMapper objectMapper;
  private final String senderAddress;
  private final int batchSize;

  public NotificationDeliveryWorker(
      NotificationOutboxRepository outbox,
      JavaMailSender mailSender,
      ObjectMapper objectMapper,
      @Value("${faceattend.notifications.smtp.from:}") String senderAddress,
      @Value("${faceattend.notifications.batch-size:20}") int batchSize) {
    this.outbox = outbox;
    this.mailSender = mailSender;
    this.objectMapper = objectMapper;
    this.senderAddress = senderAddress;
    this.batchSize = Math.max(1, Math.min(batchSize, 100));
  }

  @Scheduled(fixedDelayString = "${faceattend.notifications.poll-interval-ms:30000}")
  public void deliverDueNotifications() {
    List<NotificationOutboxRepository.OutboxMessage> messages = outbox.claimDue(batchSize);
    for (NotificationOutboxRepository.OutboxMessage message : messages) {
      deliver(message);
    }
  }

  private void deliver(NotificationOutboxRepository.OutboxMessage message) {
    String body;
    try {
      validateRecipient(message.recipientEmail());
      body = renderBody(message);
    } catch (InvalidRecipientException exception) {
      outbox.markFailure(message.id(), message.attemptCount(), "INVALID_RECIPIENT", true);
      LOGGER.warn("Notification {} failed recipient validation", message.id());
      return;
    } catch (RuntimeException exception) {
      outbox.markFailure(
          message.id(), message.attemptCount(), "INVALID_NOTIFICATION_PAYLOAD", true);
      LOGGER.warn("Notification {} contains an invalid payload", message.id());
      return;
    }

    SimpleMailMessage email = new SimpleMailMessage();
    email.setFrom(senderAddress);
    email.setTo(message.recipientEmail());
    email.setSubject(message.subject());
    email.setText(body);
    try {
      mailSender.send(email);
    } catch (MailAuthenticationException exception) {
      outbox.markFailure(message.id(), message.attemptCount(), "SMTP_AUTH_FAILED", true);
      LOGGER.error("Notification {} failed SMTP authentication", message.id());
      return;
    } catch (MailException exception) {
      outbox.markFailure(message.id(), message.attemptCount(), "SMTP_DELIVERY_FAILED", false);
      LOGGER.warn("Notification {} encountered a transient SMTP delivery failure", message.id());
      return;
    } catch (RuntimeException exception) {
      outbox.markFailure(message.id(), message.attemptCount(), "SMTP_DELIVERY_FAILED", false);
      LOGGER.warn("Notification {} encountered an unexpected delivery failure", message.id());
      return;
    }

    try {
      outbox.markSent(message.id());
    } catch (RuntimeException exception) {
      // The SMTP server may already have accepted the message. Leave the lease to expire rather
      // than marking a possibly delivered message as a permanent content failure.
      LOGGER.error(
          "Notification {} was sent but its outbox status could not be updated", message.id());
    }
  }

  private String renderBody(NotificationOutboxRepository.OutboxMessage message) {
    try {
      JsonNode payload = objectMapper.readTree(message.payloadJson());
      String employeeName = safeText(payload.path("employeeName").asText(), "Employee", 100);
      String action = safeText(payload.path("action").asText(), "attendance", 20);
      String occurredAt = EMAIL_TIME.format(Instant.parse(payload.path("occurredAt").asText()));
      String location = safeText(payload.path("kioskLocation").asText(), "registered kiosk", 100);

      if ("ATTENDANCE_LATE".equals(message.notificationType())
          || "HR_ATTENDANCE_ALERT".equals(message.notificationType())) {
        String employeeNumber = safeText(payload.path("employeeNumber").asText(), "", 50);
        String reason = safeText(payload.path("alertReason").asText(), "Attendance exception", 250);
        return "FaceAttend HR alert\n\n"
            + "Employee: "
            + employeeName
            + (employeeNumber.isBlank() ? "" : " (" + employeeNumber + ")")
            + "\nAction: "
            + action
            + "\nRecorded at: "
            + occurredAt
            + " (Africa/Nairobi)"
            + "\nKiosk location: "
            + location
            + "\nReason: "
            + reason
            + "\n\nPlease review this attendance exception in FaceAttend.";
      }

      return "Hello "
          + employeeName
          + ",\n\nYour "
          + action.toLowerCase().replace('_', ' ')
          + " was recorded at "
          + occurredAt
          + " (Africa/Nairobi).\nKiosk location: "
          + location
          + ".\n\nIf you believe this is incorrect, please contact HR.";
    } catch (Exception exception) {
      throw new IllegalArgumentException("Invalid notification payload", exception);
    }
  }

  private static void validateRecipient(String value) {
    try {
      InternetAddress[] addresses = InternetAddress.parse(value, true);
      if (addresses.length != 1 || !value.equals(addresses[0].getAddress())) {
        throw new InvalidRecipientException();
      }
      addresses[0].validate();
    } catch (AddressException exception) {
      throw new InvalidRecipientException();
    }
  }

  private static String safeText(String value, String fallback, int maxLength) {
    if (value == null || value.isBlank()) {
      return fallback;
    }
    String normalized = value.replaceAll("[\\p{Cntrl}]", " ").trim();
    return normalized.length() > maxLength
        ? normalized.substring(0, maxLength)
        : normalized;
  }

  private static final class InvalidRecipientException extends RuntimeException {}
}
