package com.faceattend.modules.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class NotificationDeliveryWorkerTest {
  private NotificationOutboxRepository outbox;
  private JavaMailSender mailSender;
  private NotificationDeliveryWorker worker;

  @BeforeEach
  void setUp() {
    outbox = org.mockito.Mockito.mock(NotificationOutboxRepository.class);
    mailSender = org.mockito.Mockito.mock(JavaMailSender.class);
    worker =
        new NotificationDeliveryWorker(
            outbox, mailSender, new ObjectMapper(), "attendance@example.test", 20);
  }

  @Test
  void sendsOnlyTheBoundedAttendanceTemplateAndMarksOutboxSent() {
    UUID id = UUID.randomUUID();
    when(outbox.claimDue(20))
        .thenReturn(
            List.of(
                new NotificationOutboxRepository.OutboxMessage(
                    id,
                    "ATTENDANCE_CHECKED_IN",
                    "employee@example.test",
                    "FaceAttend attendance recorded",
                    """
                    {"employeeName":"Robin","action":"CHECK_IN","occurredAt":"2026-12-20T08:00:00Z","kioskLocation":"Main lobby"}
                    """,
                    1)));

    worker.deliverDueNotifications();

    ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(mailSender).send(message.capture());
    assertThat(message.getValue().getFrom()).isEqualTo("attendance@example.test");
    assertThat(message.getValue().getTo()).containsExactly("employee@example.test");
    assertThat(message.getValue().getSubject()).isEqualTo("FaceAttend attendance recorded");
    assertThat(message.getValue().getText())
        .contains("Robin")
        .contains("check in")
        .contains("20 Dec 2026, 11:00:00")
        .contains("Main lobby")
        .doesNotContain("embedding", "face image", "recognition score");
    verify(outbox).markSent(id);
  }

  @Test
  void rejectsMalformedRecipientsWithoutCallingSmtp() {
    UUID id = UUID.randomUUID();
    when(outbox.claimDue(20))
        .thenReturn(
            List.of(
                new NotificationOutboxRepository.OutboxMessage(
                    id,
                    "ATTENDANCE_CHECKED_IN",
                    "not an email address",
                    "FaceAttend attendance recorded",
                    """
                    {"employeeName":"Robin","action":"CHECK_IN","occurredAt":"2026-12-20T08:00:00Z","kioskLocation":"Main lobby"}
                    """,
                    1)));

    worker.deliverDueNotifications();

    verify(mailSender, never()).send(any(SimpleMailMessage.class));
    verify(outbox).markFailure(id, 1, "INVALID_RECIPIENT", true);
  }

  @Test
  void retriesTransientSmtpFailuresAndStopsOnAuthenticationFailure() {
    UUID transientId = UUID.randomUUID();
    UUID authId = UUID.randomUUID();
    var transientMessage = message(transientId);
    var authMessage = message(authId);
    when(outbox.claimDue(20)).thenReturn(List.of(transientMessage, authMessage));
    doThrow(new MailSendException("private SMTP details"))
        .when(mailSender)
        .send(any(SimpleMailMessage.class));
    doThrow(new MailAuthenticationException("private credentials"))
        .when(mailSender)
        .send(any(SimpleMailMessage.class));

    worker.deliverDueNotifications();

    verify(outbox).markFailure(transientId, 1, "SMTP_DELIVERY_FAILED", false);
    verify(outbox).markFailure(authId, 1, "SMTP_AUTH_FAILED", true);
  }

  private static NotificationOutboxRepository.OutboxMessage message(UUID id) {
    return new NotificationOutboxRepository.OutboxMessage(
        id,
        "ATTENDANCE_CHECKED_OUT",
        "employee@example.test",
        "FaceAttend attendance recorded",
        """
        {"employeeName":"Robin","action":"CHECK_OUT","occurredAt":"2026-12-20T17:00:00Z","kioskLocation":"Main lobby"}
        """,
        1);
  }
}
