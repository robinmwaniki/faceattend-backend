package com.faceattend.modules.reporting;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Component
@Profile("!test")
@ConditionalOnProperty(
    name = {"faceattend.reporting.scheduler.enabled", "faceattend.notifications.smtp.enabled"},
    havingValue = "true")
public class ScheduledReportDeliveryWorker {
  private static final Logger LOGGER =
      LoggerFactory.getLogger(ScheduledReportDeliveryWorker.class);
  private static final String PDF = "PDF";
  private static final String XLSX = "XLSX";
  private static final String PDF_CONTENT_TYPE = "application/pdf";
  private static final String XLSX_CONTENT_TYPE =
      "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

  private final ScheduledReportRunRepository runs;
  private final AttendancePdfReportService pdfReports;
  private final AttendanceExcelReportService excelReports;
  private final JavaMailSender mailSender;
  private final ObjectMapper objectMapper;
  private final String senderAddress;
  private final int batchSize;

  public ScheduledReportDeliveryWorker(
      ScheduledReportRunRepository runs,
      AttendancePdfReportService pdfReports,
      AttendanceExcelReportService excelReports,
      JavaMailSender mailSender,
      ObjectMapper objectMapper,
      @Value("${faceattend.notifications.smtp.from:}") String senderAddress,
      @Value("${faceattend.reporting.scheduler.batch-size:10}") int batchSize) {
    this.runs = runs;
    this.pdfReports = pdfReports;
    this.excelReports = excelReports;
    this.mailSender = mailSender;
    this.objectMapper = objectMapper;
    this.senderAddress = senderAddress;
    this.batchSize = Math.max(1, Math.min(batchSize, 50));
  }

  @Scheduled(fixedDelayString = "${faceattend.reporting.scheduler.poll-interval-ms:30000}")
  public void deliverDueReports() {
    for (ScheduledReportRunRepository.ClaimedReportRun run : runs.claimDue(batchSize)) {
      try {
        process(run);
      } catch (RuntimeException exception) {
        LOGGER.error("Scheduled report run {} could not be finalized", run.id());
      }
    }
  }

  private void process(ScheduledReportRunRepository.ClaimedReportRun run) {
    Set<String> authorizedRecipients;
    try {
      authorizedRecipients = runs.currentlyAuthorizedRecipients();
    } catch (RuntimeException exception) {
      runs.markFailure(run.id(), run.attemptCount(), "RECIPIENT_AUTHORIZATION_UNAVAILABLE", false);
      LOGGER.warn("Scheduled report run {} could not verify recipient authority", run.id());
      return;
    }

    List<String> recipients;
    try {
      recipients = validateRecipients(run.recipientEmailsJson(), authorizedRecipients);
    } catch (RuntimeException exception) {
      runs.markFailure(run.id(), run.attemptCount(), "RECIPIENT_AUTHORIZATION_FAILED", true);
      LOGGER.warn("Scheduled report run {} has recipients that are no longer authorized", run.id());
      return;
    }

    byte[] attachment;
    String filename;
    String contentType;
    try {
      if (PDF.equals(run.reportFormat())) {
        attachment =
            pdfReports.generate(
                run.periodStart(), run.periodEnd(), run.employeeReference(), null);
        filename = "attendance-report-" + run.periodStart() + "-to-" + run.periodEnd() + ".pdf";
        contentType = PDF_CONTENT_TYPE;
      } else if (XLSX.equals(run.reportFormat())) {
        attachment =
            excelReports.generate(
                run.periodStart(), run.periodEnd(), run.employeeReference(), null);
        filename = "attendance-report-" + run.periodStart() + "-to-" + run.periodEnd() + ".xlsx";
        contentType = XLSX_CONTENT_TYPE;
      } else {
        runs.markFailure(run.id(), run.attemptCount(), "UNSUPPORTED_REPORT_FORMAT", true);
        return;
      }
    } catch (ResponseStatusException exception) {
      boolean permanent =
          exception.getStatusCode() == HttpStatus.BAD_REQUEST
              || exception.getStatusCode() == HttpStatus.PAYLOAD_TOO_LARGE;
      runs.markFailure(
          run.id(),
          run.attemptCount(),
          permanent ? "REPORT_REQUEST_REJECTED" : "REPORT_GENERATION_FAILED",
          permanent);
      LOGGER.warn("Scheduled report run {} failed report generation", run.id());
      return;
    } catch (RuntimeException exception) {
      runs.markFailure(run.id(), run.attemptCount(), "REPORT_GENERATION_FAILED", false);
      LOGGER.warn("Scheduled report run {} failed report generation", run.id());
      return;
    }

    if (!runs.ownsActiveLease(run.id(), run.attemptCount())) {
      LOGGER.warn("Scheduled report run {} lost its processing lease before delivery", run.id());
      return;
    }

    try {
      authorizedRecipients = runs.currentlyAuthorizedRecipients();
    } catch (RuntimeException exception) {
      runs.markFailure(run.id(), run.attemptCount(), "RECIPIENT_AUTHORIZATION_UNAVAILABLE", false);
      LOGGER.warn("Scheduled report run {} could not recheck recipient authority", run.id());
      return;
    }
    try {
      recipients = validateRecipients(run.recipientEmailsJson(), authorizedRecipients);
    } catch (RuntimeException exception) {
      runs.markFailure(run.id(), run.attemptCount(), "RECIPIENT_AUTHORIZATION_FAILED", true);
      LOGGER.warn("Scheduled report run {} lost recipient authorization before delivery", run.id());
      return;
    }

    try {
      MimeMessage message = mailSender.createMimeMessage();
      MimeMessageHelper helper =
          new MimeMessageHelper(message, true, StandardCharsets.UTF_8.name());
      helper.setFrom(senderAddress);
      helper.setTo(InternetAddress.parse("undisclosed-recipients:;", true));
      helper.setBcc(recipients.toArray(String[]::new));
      helper.setSubject(
          "FaceAttend scheduled attendance report: "
              + run.periodStart()
              + " to "
              + run.periodEnd());
      helper.setText(
          "Your scheduled attendance report is attached.\n\n"
              + "Reporting period: "
              + run.periodStart()
              + " to "
              + run.periodEnd()
              + "\nTime zone: Africa/Nairobi\n"
              + "This report was generated from authoritative attendance records.",
          false);
      helper.addAttachment(filename, new ByteArrayResource(attachment), contentType);
      mailSender.send(message);
    } catch (MailAuthenticationException exception) {
      runs.markFailure(run.id(), run.attemptCount(), "SMTP_AUTH_FAILED", true);
      LOGGER.error("Scheduled report run {} failed SMTP authentication", run.id());
      return;
    } catch (MailException | MessagingException exception) {
      runs.markFailure(run.id(), run.attemptCount(), "SMTP_DELIVERY_FAILED", false);
      LOGGER.warn("Scheduled report run {} encountered an SMTP delivery failure", run.id());
      return;
    } catch (RuntimeException exception) {
      runs.markFailure(run.id(), run.attemptCount(), "SMTP_DELIVERY_FAILED", false);
      LOGGER.warn("Scheduled report run {} encountered an unexpected delivery failure", run.id());
      return;
    }

    if (!runs.markSent(run.id(), run.attemptCount())) {
      LOGGER.error(
          "Scheduled report run {} was accepted by SMTP but its lease could not be finalized",
          run.id());
    }
  }

  private List<String> validateRecipients(String recipientsJson, Set<String> authorizedEmails) {
    try {
      String[] recipients = objectMapper.readValue(recipientsJson, String[].class);
      if (recipients == null || recipients.length == 0 || recipients.length > 20) {
        throw new IllegalArgumentException("Invalid recipient count");
      }
      List<String> validated = new ArrayList<>(recipients.length);
      Set<String> uniqueRecipients = new HashSet<>();
      for (String recipient : recipients) {
        String address = validateAddress(recipient);
        String normalized = address.toLowerCase(Locale.ROOT);
        if (!uniqueRecipients.add(normalized) || !authorizedEmails.contains(normalized)) {
          throw new IllegalArgumentException("Recipient is not currently authorized");
        }
        validated.add(address);
      }
      return List.copyOf(validated);
    } catch (Exception exception) {
      throw new IllegalArgumentException("Scheduled report recipients are invalid", exception);
    }
  }

  private String validateAddress(String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("Recipient is blank");
    }
    try {
      InternetAddress[] addresses = InternetAddress.parse(value, true);
      if (addresses.length != 1 || !value.equals(addresses[0].getAddress())) {
        throw new IllegalArgumentException("Recipient address is invalid");
      }
      addresses[0].validate();
      return value;
    } catch (AddressException exception) {
      throw new IllegalArgumentException("Recipient address is invalid", exception);
    }
  }
}
