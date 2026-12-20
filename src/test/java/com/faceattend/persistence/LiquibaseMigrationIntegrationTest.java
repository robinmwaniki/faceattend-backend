package com.faceattend.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class LiquibaseMigrationIntegrationTest {

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_test")
          .withUsername("faceattend_test")
          .withPassword("test-only-password");

  @DynamicPropertySource
  static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private JdbcTemplate jdbcTemplate;

  @Autowired private SpringLiquibase liquibase;

  @Test
  void appliesAllChangesetsExactlyOnceToAnEmptyDatabase() {
    Integer executedChangesets =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM databasechangelog WHERE exectype = 'EXECUTED'", Integer.class);
    String migratedTable =
        jdbcTemplate.queryForObject(
            "SELECT to_regclass('public.platform_metadata')::text", String.class);
    String accountTable =
        jdbcTemplate.queryForObject(
            "SELECT to_regclass('public.user_account')::text", String.class);

    assertThat(executedChangesets).isEqualTo(15);
    assertThat(migratedTable).isEqualTo("platform_metadata");
    assertThat(accountTable).isEqualTo("user_account");
  }


  @Test
  void createsAttendanceEventTablesIndexesAndImmutabilityTrigger() {
    Integer tableCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM information_schema.tables
            WHERE table_schema = 'public'
              AND table_name IN ('attendance_challenge', 'attendance_event', 'attendance_session')
            """,
            Integer.class);
    Integer indexCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM pg_indexes
            WHERE schemaname = 'public'
              AND indexname IN (
                'ix_attendance_challenge_kiosk_expiry',
                'ix_attendance_challenge_employee_created',
                'uq_attendance_event_kiosk_idempotency',
                'ix_attendance_event_employee_time',
                'ix_attendance_event_kiosk_time',
                'uq_attendance_session_open_employee',
                'ix_attendance_session_employee_started'
              )
            """,
            Integer.class);
    Integer triggerCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM pg_trigger
            WHERE tgname = 'trg_attendance_event_immutable'
              AND NOT tgisinternal
            """,
            Integer.class);

    assertThat(tableCount).isEqualTo(3);
    assertThat(indexCount).isEqualTo(7);
    assertThat(triggerCount).isEqualTo(1);
  }


  @Test
  void createsNotificationPreferenceAndDurableOutboxTables() {
    Integer tableCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM information_schema.tables
            WHERE table_schema = 'public'
              AND table_name IN ('notification_preference', 'notification_outbox')
            """,
            Integer.class);
    Integer indexCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM pg_indexes
            WHERE schemaname = 'public'
              AND indexname IN (
                'uq_notification_event_type_recipient',
                'ix_notification_outbox_due',
                'ix_notification_outbox_stale_processing',
                'ix_notification_outbox_event'
              )
            """,
            Integer.class);

    assertThat(tableCount).isEqualTo(2);
    assertThat(indexCount).isEqualTo(4);
  }

  @Test
  void repeatedLiquibaseUpdateDoesNotReapplyChangesetsOrDuplicateSeedData() {
    Integer initialChangesets =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM databasechangelog WHERE exectype = 'EXECUTED'", Integer.class);
    Integer initialRoles = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM role", Integer.class);

    assertThatCode(() -> liquibase.afterPropertiesSet()).doesNotThrowAnyException();

    Integer changesetsAfterRepeat =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM databasechangelog WHERE exectype = 'EXECUTED'", Integer.class);
    Integer rolesAfterRepeat =
        jdbcTemplate.queryForObject("SELECT COUNT(*) FROM role", Integer.class);

    assertThat(changesetsAfterRepeat).isEqualTo(initialChangesets);
    assertThat(rolesAfterRepeat).isEqualTo(initialRoles).isEqualTo(4);
  }

  @Test
  void identityTablesUseUuidAndTimezoneAwareTimestamps() {
    String idType =
        jdbcTemplate.queryForObject(
            """
            SELECT data_type
            FROM information_schema.columns
            WHERE table_schema = 'public'
            AND table_name = 'user_account'
            AND column_name = 'id'
            """,
            String.class);
    String createdAtType =
        jdbcTemplate.queryForObject(
            """
            SELECT data_type
            FROM information_schema.columns
            WHERE table_schema = 'public'
            AND table_name = 'user_account'
            AND column_name = 'created_at'
            """,
            String.class);

    assertThat(idType).isEqualTo("uuid");
    assertThat(createdAtType).isEqualTo("timestamp with time zone");
  }

  @Test
  void allIdentityLifecycleTimestampsAreTimezoneAware() {
    Integer timestampColumnCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM information_schema.columns
            WHERE table_schema = 'public'
            AND table_name IN (
              'department', 'user_account', 'role', 'user_role',
              'manager_scope', 'account_recovery_token', 'user_session'
            )
            AND data_type = 'timestamp with time zone'
            """,
            Integer.class);

    assertThat(timestampColumnCount).isEqualTo(18);
  }

  @Test
  void createsExpectedIdentityTablesAndIndexes() {
    Integer tableCount =
        jdbcTemplate.queryForObject(
            """
SELECT COUNT(*)
FROM information_schema.tables
WHERE table_schema = 'public'
AND table_name IN (
  'department', 'user_account', 'role', 'user_role',
  'manager_scope', 'account_recovery_token', 'user_session',
  'access_control_audit', 'audit_chain_head', 'audit_event', 'employee', 'employee_status_history'
)
""",
            Integer.class);
    Integer indexCount =
        jdbcTemplate.queryForObject(
            """
SELECT COUNT(*)
FROM pg_indexes
WHERE schemaname = 'public'
AND indexname IN (
  'ix_user_role_role_id', 'ix_manager_scope_active_user',
  'ix_manager_scope_department', 'ix_account_recovery_token_user_expiry',
  'ix_account_recovery_token_active', 'ix_user_session_active_user_expiry',
  'ix_access_control_audit_target_time', 'ix_access_control_audit_actor_time',
  'ix_audit_event_actor_sequence', 'ix_audit_event_target_sequence',
  'ix_audit_event_occurred_at', 'ix_account_recovery_token_user_created_at',
  'ix_employee_department_active_number', 'uq_employee_number_normalized',
  'uq_employee_user_account', 'uq_department_code_normalized', 'ix_employee_status_history_employee_effective'
)
""",
            Integer.class);

    assertThat(tableCount).isEqualTo(12);
    assertThat(indexCount).isEqualTo(17);
  }

  @Test
  void createsIdentityForeignKeysAndCheckConstraints() {
    Integer foreignKeyCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM pg_constraint
            WHERE contype = 'f'
            AND conname IN (
              'fk_user_role_user', 'fk_user_role_role', 'fk_user_role_assigned_by',
              'fk_manager_scope_user', 'fk_manager_scope_department',
              'fk_manager_scope_granted_by', 'fk_account_recovery_token_user',
              'fk_user_session_user'
            )
            """,
            Integer.class);
    Integer checkConstraintCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM pg_constraint
            WHERE contype = 'c'
            AND conname IN (
              'ck_department_code_not_blank', 'ck_department_name_not_blank',
              'ck_user_account_username_not_blank', 'ck_user_account_password_hash_not_blank',
              'ck_user_account_status', 'ck_role_code_not_blank', 'ck_role_name_not_blank',
              'ck_manager_scope_revocation', 'ck_account_recovery_token_hash_not_blank',
              'ck_account_recovery_token_expiry', 'ck_account_recovery_token_consumed',
              'ck_user_session_token_hash_not_blank', 'ck_user_session_expiry',
              'ck_user_session_revocation'
            )
            """,
            Integer.class);

    assertThat(foreignKeyCount).isEqualTo(8);
    assertThat(checkConstraintCount).isEqualTo(14);
  }

  @Test
  void seedsTheFourPlatformRoles() {
    Integer roleCount = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM role", Integer.class);

    assertThat(roleCount).isEqualTo(4);
  }

  @Test
  void storesNoPlaintextCredentialColumns() {
    Integer credentialColumnCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM information_schema.columns
            WHERE table_schema = 'public'
            AND table_name IN ('user_account', 'account_recovery_token', 'user_session')
            AND column_name IN ('password', 'token', 'refresh_token', 'recovery_token')
            """,
            Integer.class);

    assertThat(credentialColumnCount).isZero();
  }

  @Test
  void baselineCreatesExpectedDatabaseConstraints() {
    Integer constraintCount =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM pg_constraint
            WHERE conrelid = 'public.platform_metadata'::regclass
            AND conname IN (
              'uq_platform_metadata_key',
              'ck_platform_metadata_key_not_blank'
            )
            """,
            Integer.class);

    assertThat(constraintCount).isEqualTo(2);
  }
}
