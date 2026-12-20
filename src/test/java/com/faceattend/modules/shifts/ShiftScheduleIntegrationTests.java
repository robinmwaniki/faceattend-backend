package com.faceattend.modules.shifts;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.faceattend.identity.AuthService;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class ShiftScheduleIntegrationTests {
  private static final ZoneId BUSINESS_ZONE = ZoneId.of("Africa/Nairobi");

  @Container
  static final PostgreSQLContainer<?> POSTGRES =
      new PostgreSQLContainer<>("postgres:17.6-alpine")
          .withDatabaseName("faceattend_shift_test")
          .withUsername("faceattend_test")
          .withPassword("test-only-password");

  @DynamicPropertySource
  static void registerDatabaseProperties(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", POSTGRES::getUsername);
    registry.add("spring.datasource.password", POSTGRES::getPassword);
  }

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;
  @Autowired private PasswordEncoder passwordEncoder;
  @Autowired private AuthService authService;
  @Autowired private ObjectMapper objectMapper;

  private UUID hrId;
  private UUID departmentId;
  private UUID employeeId;
  private UUID secondDepartmentId;
  private String hrUsername;
  private String token;
  private final String password = "Strong-test-password-123!";

  @BeforeEach
  void setUp() {
    hrId = UUID.randomUUID();
    departmentId = UUID.randomUUID();
    employeeId = UUID.randomUUID();
    hrUsername = "shift-hr-" + UUID.randomUUID();
    insertAccount(hrId, hrUsername, "HR_MANAGER");
    jdbc.update(
        "INSERT INTO department (id, code, name) VALUES (?, ?, ?)",
        departmentId,
        "D-" + departmentId.toString().substring(0, 8),
        "Shift Test Department");
    jdbc.update(
        """
        INSERT INTO employee (
          id, employee_number, employee_number_normalized, first_name, last_name,
          department_id, hire_date
        ) VALUES (?, ?, ?, ?, ?, ?, ?)
        """,
        employeeId,
        "E-" + employeeId.toString().substring(0, 8),
        "E-" + employeeId.toString().substring(0, 8).toUpperCase(),
        "Test",
        "Employee",
        departmentId,
        java.sql.Date.valueOf(LocalDate.now(BUSINESS_ZONE)));
    jdbc.update(
        """
        INSERT INTO employee_department_history (
          id, employee_id, department_id, effective_from, created_by_user_id
        ) VALUES (?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        employeeId,
        departmentId,
        java.sql.Date.valueOf(LocalDate.now(BUSINESS_ZONE)),
        hrId);
    token = authService.login(hrUsername, password).accessToken();
  }

  @AfterEach
  void cleanUp() {
    jdbc.update("DELETE FROM shift_schedule_assignment");
    jdbc.update("DELETE FROM company_holiday");
    jdbc.update("DELETE FROM shift_schedule");
    jdbc.update("DELETE FROM employee_status_history WHERE employee_id = ?", employeeId);
    jdbc.update("DELETE FROM employee_department_history WHERE employee_id = ?", employeeId);
    jdbc.update("DELETE FROM employee WHERE id = ?", employeeId);
    if (secondDepartmentId != null) {
      jdbc.update("DELETE FROM department WHERE id = ?", secondDepartmentId);
    }
    jdbc.update("DELETE FROM department WHERE id = ?", departmentId);
    jdbc.update("DELETE FROM user_session WHERE user_id = ?", hrId);
    jdbc.update("DELETE FROM user_role WHERE user_id = ?", hrId);
    jdbc.update("DELETE FROM user_account WHERE id = ?", hrId);
  }

  @Test
  void employeeAssignmentOverridesDepartmentAssignmentAndOverlapsAreRejected()
      throws Exception {
    LocalDate monday = nextMonday();
    UUID departmentSchedule =
        createSchedule("DEPARTMENT_DAY", "08:00:00", "17:00:00", 10, "[1,2,3,4,5]");
    UUID employeeSchedule =
        createSchedule("EMPLOYEE_LATE", "10:00:00", "19:00:00", 5, "[1,2,3,4,5]");

    createAssignment(
        departmentSchedule,
        "\"departmentId\":\"" + departmentId + "\"",
        monday);
    mockMvc
        .perform(
            get("/api/v1/admin/shift-schedules/resolve")
                .header("Authorization", "Bearer " + token)
                .param("employeeId", employeeId.toString())
                .param("workDate", monday.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scheduleCode").value("DEPARTMENT_DAY"))
        .andExpect(jsonPath("$.scheduled").value(true));

    LocalDate tuesday = monday.plusDays(1);
    createAssignment(
        employeeSchedule,
        "\"employeeId\":\"" + employeeId + "\"",
        tuesday);
    mockMvc
        .perform(
            get("/api/v1/admin/shift-schedules/resolve")
                .header("Authorization", "Bearer " + token)
                .param("employeeId", employeeId.toString())
                .param("workDate", tuesday.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scheduleCode").value("EMPLOYEE_LATE"))
        .andExpect(jsonPath("$.startTime").value("10:00:00"));

    mockMvc
        .perform(
            post("/api/v1/admin/shift-schedules/assignments")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "shiftScheduleId": "%s",
                      "employeeId": "%s",
                      "effectiveFrom": "%s"
                    }
                    """
                        .formatted(departmentSchedule, employeeId, tuesday)))
        .andExpect(status().isConflict());

    mockMvc
        .perform(
            put("/api/v1/admin/shift-schedules/" + employeeSchedule)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "code": "EMPLOYEE_LATE",
                      "name": "Changed after assignment",
                      "startTime": "09:00:00",
                      "endTime": "18:00:00",
                      "gracePeriodMinutes": 5,
                      "workingDays": [1,2,3,4,5]
                    }
                    """))
        .andExpect(status().isConflict());
  }

  @Test
  void resolvesOvernightShiftsAndCompanyAndDepartmentHolidays() throws Exception {
    LocalDate monday = nextMonday();
    UUID nightSchedule = createSchedule("NIGHT_SHIFT", "22:00:00", "06:00:00", 15, "[1,2,3,4,5]");
    createAssignment(
        nightSchedule,
        "\"employeeId\":\"" + employeeId + "\"",
        monday);

    Instant afterMidnight =
        monday
            .atTime(LocalTime.of(22, 0))
            .atZone(BUSINESS_ZONE)
            .toInstant()
            .plusSeconds(4 * 60 * 60L);
    mockMvc
        .perform(
            get("/api/v1/admin/shift-schedules/resolve-at")
                .header("Authorization", "Bearer " + token)
                .param("employeeId", employeeId.toString())
                .param("at", afterMidnight.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.workDate").value(monday.toString()))
        .andExpect(jsonPath("$.overnight").value(true))
        .andExpect(jsonPath("$.scheduled").value(true));

    mockMvc
        .perform(
            post("/api/v1/admin/company-holidays")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"holidayDate":"%s","name":"Company Holiday","departmentId":null}
                    """
                        .formatted(monday)))
        .andExpect(status().isCreated());

    mockMvc
        .perform(
            post("/api/v1/admin/company-holidays")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {"holidayDate":"%s","name":"Department Holiday","departmentId":"%s"}
                    """
                        .formatted(monday, departmentId)))
        .andExpect(status().isCreated());

    mockMvc
        .perform(
            get("/api/v1/admin/shift-schedules/resolve")
                .header("Authorization", "Bearer " + token)
                .param("employeeId", employeeId.toString())
                .param("workDate", monday.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.holiday").value(true))
        .andExpect(jsonPath("$.holidayName").value("Department Holiday"))
        .andExpect(jsonPath("$.scheduled").value(false));
  }

  @Test
  void historicalDepartmentScheduleResolutionSurvivesEmployeeTransfer() throws Exception {
    LocalDate today = LocalDate.now(BUSINESS_ZONE);
    LocalDate yesterday = today.minusDays(1);
    secondDepartmentId = UUID.randomUUID();
    jdbc.update(
        "INSERT INTO department (id, code, name) VALUES (?, ?, ?)",
        secondDepartmentId,
        "D-" + secondDepartmentId.toString().substring(0, 8),
        "Transfer Destination");
    jdbc.update(
        "UPDATE employee SET hire_date = ? WHERE id = ?",
        java.sql.Date.valueOf(yesterday),
        employeeId);
    jdbc.update(
        """
        UPDATE employee_department_history
        SET effective_from = ?
        WHERE employee_id = ? AND effective_to IS NULL
        """,
        java.sql.Date.valueOf(yesterday),
        employeeId);

    UUID schedule =
        createSchedule("HISTORICAL_DEPT", "08:00:00", "17:00:00", 5, "[1,2,3,4,5,6,7]");
    jdbc.update(
        """
        INSERT INTO shift_schedule_assignment (
          id, shift_schedule_id, department_id, effective_from, created_by_user_id
        ) VALUES (?, ?, ?, ?, ?)
        """,
        UUID.randomUUID(),
        schedule,
        departmentId,
        java.sql.Date.valueOf(yesterday),
        hrId);

    mockMvc
        .perform(
            put("/api/v1/employees/" + employeeId)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "employeeNumber": "%s",
                      "firstName": "Test",
                      "lastName": "Employee",
                      "departmentId": "%s",
                      "hireDate": "%s"
                    }
                    """
                        .formatted(
                            "E-" + employeeId.toString().substring(0, 8),
                            secondDepartmentId,
                            yesterday)))
        .andExpect(status().isOk());

    mockMvc
        .perform(
            get("/api/v1/admin/shift-schedules/resolve")
                .header("Authorization", "Bearer " + token)
                .param("employeeId", employeeId.toString())
                .param("workDate", yesterday.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.scheduleCode").value("HISTORICAL_DEPT"))
        .andExpect(jsonPath("$.scheduled").value(true));

    mockMvc
        .perform(
            get("/api/v1/admin/shift-schedules/resolve")
                .header("Authorization", "Bearer " + token)
                .param("employeeId", employeeId.toString())
                .param("workDate", today.toString()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.hasAssignment").value(false))
        .andExpect(jsonPath("$.scheduled").value(false));
  }

  @Test
  void concurrentOverlappingEmployeeAssignmentsAllowOnlyOneWriter() throws Exception {
    LocalDate effectiveFrom = nextMonday();
    UUID firstSchedule =
        createSchedule("CONCURRENT_A", "08:00:00", "16:00:00", 5, "[1,2,3,4,5,6,7]");
    UUID secondSchedule =
        createSchedule("CONCURRENT_B", "09:00:00", "17:00:00", 5, "[1,2,3,4,5,6,7]");
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService executor = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> first =
          executor.submit(
              () -> {
                start.await();
                return createAssignmentStatus(firstSchedule, effectiveFrom);
              });
      Future<Integer> second =
          executor.submit(
              () -> {
                start.await();
                return createAssignmentStatus(secondSchedule, effectiveFrom);
              });
      start.countDown();
      int firstStatus = first.get(20, TimeUnit.SECONDS);
      int secondStatus = second.get(20, TimeUnit.SECONDS);

      assertTrue(
          (firstStatus == 201 && secondStatus == 409)
              || (firstStatus == 409 && secondStatus == 201));
    } finally {
      executor.shutdownNow();
    }
  }

  @Test
  void rejectsInvalidSchedulesAndUnauthenticatedScheduleManagement() throws Exception {
    mockMvc
        .perform(
            post("/api/v1/admin/shift-schedules")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "code": "INVALID",
                      "name": "Invalid 24-hour shift",
                      "startTime": "08:00:00",
                      "endTime": "08:00:00",
                      "gracePeriodMinutes": 0,
                      "workingDays": [1,2,3,4,5]
                    }
                    """))
        .andExpect(status().isBadRequest());

    mockMvc
        .perform(get("/api/v1/admin/shift-schedules"))
        .andExpect(status().isUnauthorized());
  }

  private int createAssignmentStatus(UUID scheduleId, LocalDate effectiveFrom) throws Exception {
    return mockMvc
        .perform(
            post("/api/v1/admin/shift-schedules/assignments")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "shiftScheduleId": "%s",
                      "employeeId": "%s",
                      "effectiveFrom": "%s"
                    }
                    """
                        .formatted(scheduleId, employeeId, effectiveFrom)))
        .andReturn()
        .getResponse()
        .getStatus();
  }

  private UUID createSchedule(
      String code, String startTime, String endTime, int graceMinutes, String workingDays)
      throws Exception {
    String response =
        mockMvc
            .perform(
                post("/api/v1/admin/shift-schedules")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {
                          "code": "%s",
                          "name": "%s",
                          "startTime": "%s",
                          "endTime": "%s",
                          "gracePeriodMinutes": %d,
                          "workingDays": %s
                        }
                        """
                            .formatted(
                                code,
                                code.replace('_', ' '),
                                startTime,
                                endTime,
                                graceMinutes,
                                workingDays)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    JsonNode json = objectMapper.readTree(response);
    return UUID.fromString(json.get("id").asText());
  }

  private UUID createAssignment(UUID scheduleId, String targetJson, LocalDate effectiveFrom)
      throws Exception {
    String response =
        mockMvc
            .perform(
                post("/api/v1/admin/shift-schedules/assignments")
                    .header("Authorization", "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(
                        """
                        {
                          "shiftScheduleId": "%s",
                          %s,
                          "effectiveFrom": "%s"
                        }
                        """
                            .formatted(scheduleId, targetJson, effectiveFrom)))
            .andExpect(status().isCreated())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return UUID.fromString(objectMapper.readTree(response).get("id").asText());
  }

  private LocalDate nextMonday() {
    return LocalDate.now(BUSINESS_ZONE).with(TemporalAdjusters.next(DayOfWeek.MONDAY));
  }

  private void insertAccount(UUID accountId, String username, String role) {
    jdbc.update(
        """
        INSERT INTO user_account (
          id, username, username_normalized, password_hash, status,
          failed_login_attempts
        ) VALUES (?, ?, ?, ?, 'ACTIVE', 0)
        """,
        accountId,
        username,
        username,
        passwordEncoder.encode(password));
    UUID roleId = jdbc.queryForObject("SELECT id FROM role WHERE code = ?", UUID.class, role);
    jdbc.update(
        "INSERT INTO user_role (user_id, role_id, assigned_by_user_id) VALUES (?, ?, NULL)",
        accountId,
        roleId);
  }
}
