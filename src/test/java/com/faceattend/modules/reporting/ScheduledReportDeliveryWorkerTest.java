package com.faceattend.modules.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import tools.jackson.databind.ObjectMapper;

class ScheduledReportDeliveryWorkerTest {
  private ScheduledReportRunRepository runs;
  private AttendancePdfReportService pdfReports;
  private AttendanceExcelReportService excelReports;
  private JavaMailSender mailSender;
  private ScheduledReportDeliveryWorker worker;
  private MimeMessage mimeMessage;

  @BeforeEach
  void setUp() {
    runs = org.mockito.Mockito.mock(ScheduledReportRunRepository.class);
    pdfReports = org.mockito.Mockito.mock(AttendancePdfReportService.class);
    excelReports = org.mockito.Mockito.mock(AttendanceExcelReportService.class);
    mailSender = org.mockito.Mockito.mock(JavaMailSender.class);
    mimeMessage = new MimeMessage(Session.getInstance(new Properties()));
    when(mailSender.createMimeMessage()).thenReturn(mimeMessage);
    worker =
        new ScheduledReportDeliveryWorker(
            runs,
            pdfReports,
            excelReports,
            mailSender,
            new ObjectMapper(),
            "reports@example.test",
            10);
  }

  @Test
  void generatesAndAttachesPdfOnlyForCurrentlyAuthorizedRecipients() throws Exception {
    var run = run("PDF", "[\"hr@example.test\"]");
    byte[] report = new byte[] {37, 80, 68, 70};
    when(runs.claimDue(10)).thenReturn(List.of(run));
    when(runs.currentlyAuthorizedRecipients()).thenReturn(Set.of("hr@example.test"));
    when(runs.ownsActiveLease(run.id(), 1)).thenReturn(true);
    when(runs.markSent(run.id(), 1)).thenReturn(true);
    when(pdfReports.generate(run.periodStart(), run.periodEnd(), null, null)).thenReturn(report);

    worker.deliverDueReports();

    verify(pdfReports).generate(run.periodStart(), run.periodEnd(), null, null);
    verify(excelReports, never()).generate(any(), any(), any(), any());
    verify(mailSender).send(mimeMessage);
    assertThat(mimeMessage.getSubject())
        .isEqualTo("FaceAttend scheduled attendance report: 2026-12-27 to 2026-12-27");
    assertThat(mimeMessage.getRecipients(Message.RecipientType.TO)[0].toString())
        .isEqualTo("undisclosed-recipients:;");
    assertThat(mimeMessage.getRecipients(Message.RecipientType.BCC)).hasSize(1);
    assertThat(mimeMessage.getRecipients(Message.RecipientType.BCC)[0].toString())
        .isEqualTo("hr@example.test");
    mimeMessage.saveChanges();
    var multipart = (jakarta.mail.Multipart) mimeMessage.getContent();
    assertThat(multipart.getCount()).isEqualTo(2);
    assertThat(multipart.getBodyPart(1).getFileName()).isEqualTo(
        "attendance-report-2026-12-27-to-2026-12-27.pdf");
    assertThat(multipart.getBodyPart(1).getContentType()).contains("application/pdf");
    verify(runs).markSent(run.id(), 1);
  }

  @Test
  void attachesXlsxForXlsxSchedule() throws Exception {
    var run = run("XLSX", "[\"hr@example.test\"]");
    when(runs.claimDue(10)).thenReturn(List.of(run));
    when(runs.currentlyAuthorizedRecipients()).thenReturn(Set.of("hr@example.test"));
    when(runs.ownsActiveLease(run.id(), 1)).thenReturn(true);
    when(runs.markSent(run.id(), 1)).thenReturn(true);
    when(excelReports.generate(run.periodStart(), run.periodEnd(), null, null))
        .thenReturn(new byte[] {80, 75, 3, 4});

    worker.deliverDueReports();

    verify(excelReports).generate(run.periodStart(), run.periodEnd(), null, null);
    verify(mailSender).send(mimeMessage);
    mimeMessage.saveChanges();
    var multipart = (jakarta.mail.Multipart) mimeMessage.getContent();
    assertThat(multipart.getBodyPart(1).getFileName())
        .isEqualTo("attendance-report-2026-12-27-to-2026-12-27.xlsx");
    assertThat(multipart.getBodyPart(1).getContentType())
        .contains("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    verify(runs).markSent(run.id(), 1);
  }

  @Test
  void generatesXlsxAndDoesNotSendWhenLeaseWasLost() {
    var run = run("XLSX", "[\"hr@example.test\"]");
    when(runs.claimDue(10)).thenReturn(List.of(run));
    when(runs.currentlyAuthorizedRecipients()).thenReturn(Set.of("hr@example.test"));
    when(runs.ownsActiveLease(run.id(), 1)).thenReturn(false);
    when(excelReports.generate(run.periodStart(), run.periodEnd(), null, null))
        .thenReturn(new byte[] {1, 2, 3});

    worker.deliverDueReports();

    verify(excelReports).generate(run.periodStart(), run.periodEnd(), null, null);
    verify(mailSender, never()).send(any(MimeMessage.class));
    verify(runs, never()).markSent(run.id(), 1);
  }

  @Test
  void permanentlyFailsRunsWhoseRecipientsNoLongerHaveHrAuthority() {
    var run = run("PDF", "[\"former-hr@example.test\"]");
    when(runs.claimDue(10)).thenReturn(List.of(run));
    when(runs.currentlyAuthorizedRecipients()).thenReturn(Set.of("current-hr@example.test"));

    worker.deliverDueReports();

    verify(pdfReports, never()).generate(any(), any(), any(), any());
    verify(mailSender, never()).send(any(MimeMessage.class));
    verify(runs).markFailure(run.id(), 1, "RECIPIENT_AUTHORIZATION_FAILED", true);
  }

  @Test
  void rejectsCaseInsensitiveDuplicateRecipients() {
    var run = run("PDF", "[\"hr@example.test\", \"HR@example.test\"]");
    when(runs.claimDue(10)).thenReturn(List.of(run));
    when(runs.currentlyAuthorizedRecipients()).thenReturn(Set.of("hr@example.test"));

    worker.deliverDueReports();

    verify(pdfReports, never()).generate(any(), any(), any(), any());
    verify(mailSender, never()).send(any(MimeMessage.class));
    verify(runs).markFailure(run.id(), 1, "RECIPIENT_AUTHORIZATION_FAILED", true);
  }

  @Test
  void rechecksRecipientAuthorityImmediatelyBeforeSending() {
    var run = run("PDF", "[\"hr@example.test\"]");
    when(runs.claimDue(10)).thenReturn(List.of(run));
    when(runs.currentlyAuthorizedRecipients())
        .thenReturn(Set.of("hr@example.test"), Set.of());
    when(runs.ownsActiveLease(run.id(), 1)).thenReturn(true);
    when(pdfReports.generate(run.periodStart(), run.periodEnd(), null, null))
        .thenReturn(new byte[] {1});

    worker.deliverDueReports();

    verify(mailSender, never()).send(any(MimeMessage.class));
    verify(runs).markFailure(run.id(), 1, "RECIPIENT_AUTHORIZATION_FAILED", true);
  }

  @Test
  void retriesWhenCurrentRecipientAuthorityCannotBeRead() {
    var run = run("PDF", "[\"hr@example.test\"]");
    when(runs.claimDue(10)).thenReturn(List.of(run));
    when(runs.currentlyAuthorizedRecipients())
        .thenThrow(new IllegalStateException("private database details"));

    worker.deliverDueReports();

    verify(pdfReports, never()).generate(any(), any(), any(), any());
    verify(mailSender, never()).send(any(MimeMessage.class));
    verify(runs).markFailure(run.id(), 1, "RECIPIENT_AUTHORIZATION_UNAVAILABLE", false);
  }

  @Test
  void retriesTransientSmtpFailuresAndStopsOnAuthenticationFailure() {
    var transientRun = run("PDF", "[\"hr@example.test\"]");
    var authRun = run("PDF", "[\"hr@example.test\"]");
    when(runs.claimDue(10)).thenReturn(List.of(transientRun, authRun));
    when(runs.currentlyAuthorizedRecipients()).thenReturn(Set.of("hr@example.test"));
    when(runs.ownsActiveLease(transientRun.id(), 1)).thenReturn(true);
    when(runs.ownsActiveLease(authRun.id(), 1)).thenReturn(true);
    when(pdfReports.generate(any(), any(), any(), any())).thenReturn(new byte[] {1});
    when(mailSender.createMimeMessage())
        .thenAnswer(invocation -> new MimeMessage(Session.getInstance(new Properties())));
    org.mockito.Mockito.doThrow(new MailSendException("private SMTP details"))
        .doThrow(new MailAuthenticationException("private credentials"))
        .when(mailSender)
        .send(any(MimeMessage.class));

    worker.deliverDueReports();

    verify(runs).markFailure(transientRun.id(), 1, "SMTP_DELIVERY_FAILED", false);
    verify(runs).markFailure(authRun.id(), 1, "SMTP_AUTH_FAILED", true);
  }

  private static ScheduledReportRunRepository.ClaimedReportRun run(
      String format, String recipients) {
    return new ScheduledReportRunRepository.ClaimedReportRun(
        UUID.randomUUID(),
        "Daily attendance",
        format,
        recipients,
        null,
        java.time.LocalDate.of(2026, 12, 27),
        java.time.LocalDate.of(2026, 12, 27),
        1);
  }
}
