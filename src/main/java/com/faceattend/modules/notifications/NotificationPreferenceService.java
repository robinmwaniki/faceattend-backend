package com.faceattend.modules.notifications;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class NotificationPreferenceService {
  private final JdbcTemplate jdbc;

  public NotificationPreferenceService(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  @Transactional(readOnly = true)
  public boolean emailEnabled(UUID userId) {
    UUID employeeId = findEmployeeId(userId);
    if (employeeId == null) {
      return Boolean.TRUE.equals(
          jdbc.queryForObject(
              """
              SELECT COALESCE(
                (SELECT email_enabled FROM notification_preference WHERE user_id = ?),
                TRUE
              )
              """,
              Boolean.class,
              userId));
    }
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            """
            SELECT COALESCE(
              (SELECT email_enabled FROM notification_preference WHERE employee_id = ?),
              (SELECT email_enabled FROM notification_preference WHERE user_id = ?),
              TRUE
            )
            """,
            Boolean.class,
            employeeId,
            userId));
  }

  @Transactional
  public boolean setEmailEnabled(UUID userId, boolean enabled) {
    UUID employeeId = findEmployeeId(userId);
    if (employeeId == null) {
      jdbc.update(
          """
          INSERT INTO notification_preference (id, user_id, email_enabled)
          VALUES (?, ?, ?)
          ON CONFLICT (user_id)
          DO UPDATE SET email_enabled = EXCLUDED.email_enabled,
                        updated_at = CURRENT_TIMESTAMP
          """,
          UUID.randomUUID(),
          userId,
          enabled);
    } else {
      jdbc.update(
          """
          INSERT INTO notification_preference (id, employee_id, email_enabled)
          VALUES (?, ?, ?)
          ON CONFLICT (employee_id)
          DO UPDATE SET email_enabled = EXCLUDED.email_enabled,
                        updated_at = CURRENT_TIMESTAMP
          """,
          UUID.randomUUID(),
          employeeId,
          enabled);
    }
    return enabled;
  }

  private UUID findEmployeeId(UUID userId) {
    List<UUID> employees =
        jdbc.query(
            "SELECT id FROM employee WHERE user_account_id = ?",
            (rs, row) -> rs.getObject("id", UUID.class),
            userId);
    return employees.stream().findFirst().orElse(null);
  }
}
