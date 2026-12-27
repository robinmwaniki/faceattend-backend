package com.faceattend.modules.notifications;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@Profile("!test")
@EnableScheduling
@ConditionalOnProperty(
    prefix = "faceattend.notifications.smtp",
    name = "enabled",
    havingValue = "true")
public class SmtpMailConfiguration {
  @Bean
  JavaMailSender notificationMailSender(
      @Value("${faceattend.notifications.smtp.host:}") String host,
      @Value("${faceattend.notifications.smtp.port:587}") int port,
      @Value("${faceattend.notifications.smtp.username:}") String username,
      @Value("${faceattend.notifications.smtp.password:}") String password,
      @Value("${faceattend.notifications.smtp.from:}") String from,
      @Value("${faceattend.notifications.smtp.starttls-enabled:true}") boolean startTlsEnabled,
      @Value("${faceattend.notifications.smtp.starttls-required:true}") boolean startTlsRequired,
      @Value("${faceattend.notifications.smtp.ssl-enabled:false}") boolean sslEnabled) {
    if (isBlank(host)
        || isBlank(username)
        || isBlank(password)
        || isBlank(from)
        || port < 1
        || port > 65535
        || (!startTlsEnabled && !sslEnabled)
        || (startTlsRequired && !startTlsEnabled)
        || (sslEnabled && startTlsEnabled)) {
      throw new IllegalStateException(
          "SMTP is enabled but host, username, password or sender address is missing");
    }

    validateSenderAddress(from);
    JavaMailSenderImpl sender = new JavaMailSenderImpl();
    sender.setHost(host);
    sender.setPort(port);
    sender.setUsername(username);
    sender.setPassword(password);
    sender.setProtocol("smtp");
    sender.setDefaultEncoding(StandardCharsets.UTF_8.name());

    Properties properties = sender.getJavaMailProperties();
    properties.put("mail.smtp.auth", "true");
    properties.put("mail.smtp.starttls.enable", Boolean.toString(startTlsEnabled));
    properties.put("mail.smtp.starttls.required", Boolean.toString(startTlsRequired));
    properties.put("mail.smtp.ssl.enable", Boolean.toString(sslEnabled));
    properties.put("mail.smtp.ssl.checkserveridentity", "true");
    properties.put("mail.smtp.connectiontimeout", "5000");
    properties.put("mail.smtp.timeout", "10000");
    properties.put("mail.smtp.writetimeout", "10000");
    return sender;
  }

  private static void validateSenderAddress(String value) {
    try {
      InternetAddress[] addresses = InternetAddress.parse(value, true);
      if (addresses.length != 1 || !value.equals(addresses[0].getAddress())) {
        throw new IllegalStateException("SMTP sender address is invalid");
      }
      addresses[0].validate();
    } catch (AddressException exception) {
      throw new IllegalStateException("SMTP sender address is invalid");
    }
  }

  private static boolean isBlank(String value) {
    return value == null || value.isBlank();
  }
}
