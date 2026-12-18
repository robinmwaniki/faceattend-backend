package com.faceattend.modules.maintenance;

import com.faceattend.identity.AuthModels.Principal;
import com.faceattend.modules.audit.AuditEventService;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketCreateRequest;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketPage;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketPriority;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketStatus;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketUpdateRequest;
import com.faceattend.modules.maintenance.MaintenanceModels.TicketView;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MaintenanceTicketService {
  private static final int MAX_PAGE_SIZE = 100;
  private static final String SELECT =
      """
      SELECT id, title, description, kiosk_id, assigned_to_user_id, priority, status,
             created_by_user_id, resolved_by_user_id, resolved_at, closed_at,
             created_at, updated_at
      FROM maintenance_ticket
      """;

  private final JdbcTemplate jdbc;
  private final AuditEventService auditEvents;

  public MaintenanceTicketService(JdbcTemplate jdbc, AuditEventService auditEvents) {
    this.jdbc = jdbc;
    this.auditEvents = auditEvents;
  }

  @PreAuthorize("@authorizationPolicy.canManageMaintenanceTickets(authentication)")
  @Transactional
  public TicketView create(TicketCreateRequest request, Principal actor) {
    String title = normalizeRequired(request.title(), "Title", 150);
    String description = normalizeRequired(request.description(), "Description", 2000);
    TicketPriority priority =
        request.priority() == null ? TicketPriority.NORMAL : request.priority();
    validateKiosk(request.kioskId());
    validateAssignee(request.assignedToUserId());

    UUID ticketId = UUID.randomUUID();
    jdbc.update(
        """
        INSERT INTO maintenance_ticket (
          id, title, description, kiosk_id, assigned_to_user_id, priority,
          status, created_by_user_id
        ) VALUES (?, ?, ?, ?, ?, ?, 'OPEN', ?)
        """,
        ticketId,
        title,
        description,
        request.kioskId(),
        request.assignedToUserId(),
        priority.name(),
        actor.userId());
    auditEvents.record(
        actor.userId(), "MAINTENANCE_TICKET_CREATED", "MAINTENANCE_TICKET", ticketId, "SUCCESS");
    return findById(ticketId);
  }

  @PreAuthorize("@authorizationPolicy.canManageMaintenanceTickets(authentication)")
  @Transactional(readOnly = true)
  public TicketPage list(
      int page, int size, TicketStatus status, TicketPriority priority, UUID kioskId) {
    if (page < 0 || page > 100000 || size < 1 || size > MAX_PAGE_SIZE) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
    }
    StringBuilder where = new StringBuilder(" WHERE 1 = 1");
    List<Object> parameters = new ArrayList<>();
    if (status != null) {
      where.append(" AND status = ?");
      parameters.add(status.name());
    }
    if (priority != null) {
      where.append(" AND priority = ?");
      parameters.add(priority.name());
    }
    if (kioskId != null) {
      where.append(" AND kiosk_id = ?");
      parameters.add(kioskId);
    }
    Integer total =
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM maintenance_ticket" + where, Integer.class, parameters.toArray());
    List<Object> pageParameters = new ArrayList<>(parameters);
    pageParameters.add(size);
    pageParameters.add((long) page * size);
    List<TicketView> tickets =
        jdbc.query(
            SELECT + where + " ORDER BY created_at DESC, id LIMIT ? OFFSET ?",
            (rs, row) -> map(rs),
            pageParameters.toArray());
    long totalElements = total == null ? 0 : total;
    int totalPages = (int) Math.ceil((double) totalElements / size);
    return new TicketPage(tickets, totalElements, page, size, totalPages);
  }

  @PreAuthorize("@authorizationPolicy.canManageMaintenanceTickets(authentication)")
  @Transactional(readOnly = true)
  public TicketView get(UUID ticketId) {
    return findById(ticketId);
  }

  @PreAuthorize("@authorizationPolicy.canManageMaintenanceTickets(authentication)")
  @Transactional
  public TicketView update(UUID ticketId, TicketUpdateRequest request, Principal actor) {
    TicketView current = lockAndGet(ticketId);
    if (current.status() == TicketStatus.CLOSED) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Closed tickets cannot be updated");
    }
    String title = normalizeRequired(request.title(), "Title", 150);
    String description = normalizeRequired(request.description(), "Description", 2000);
    TicketPriority priority =
        request.priority() == null ? TicketPriority.NORMAL : request.priority();
    validateKiosk(request.kioskId());
    validateAssignee(request.assignedToUserId());
    jdbc.update(
        """
        UPDATE maintenance_ticket
        SET title = ?, description = ?, kiosk_id = ?, assigned_to_user_id = ?,
            priority = ?, updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        title,
        description,
        request.kioskId(),
        request.assignedToUserId(),
        priority.name(),
        ticketId);
    auditEvents.record(
        actor.userId(), "MAINTENANCE_TICKET_UPDATED", "MAINTENANCE_TICKET", ticketId, "SUCCESS");
    return findById(ticketId);
  }

  @PreAuthorize("@authorizationPolicy.canManageMaintenanceTickets(authentication)")
  @Transactional
  public TicketView start(UUID ticketId, Principal actor) {
    TicketView ticket = lockAndGet(ticketId);
    if (ticket.status() != TicketStatus.OPEN) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Only open tickets can be started");
    }
    jdbc.update(
        "UPDATE maintenance_ticket SET status = 'IN_PROGRESS', updated_at = CURRENT_TIMESTAMP "
            + "WHERE id = ?",
        ticketId);
    auditEvents.record(
        actor.userId(), "MAINTENANCE_TICKET_STARTED", "MAINTENANCE_TICKET", ticketId, "SUCCESS");
    return findById(ticketId);
  }

  @PreAuthorize("@authorizationPolicy.canManageMaintenanceTickets(authentication)")
  @Transactional
  public TicketView resolve(UUID ticketId, Principal actor) {
    TicketView ticket = lockAndGet(ticketId);
    if (ticket.status() != TicketStatus.OPEN && ticket.status() != TicketStatus.IN_PROGRESS) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Only open or in-progress tickets can be resolved");
    }
    jdbc.update(
        """
        UPDATE maintenance_ticket
        SET status = 'RESOLVED', resolved_at = CURRENT_TIMESTAMP,
            resolved_by_user_id = ?, updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        actor.userId(),
        ticketId);
    auditEvents.record(
        actor.userId(), "MAINTENANCE_TICKET_RESOLVED", "MAINTENANCE_TICKET", ticketId, "SUCCESS");
    return findById(ticketId);
  }

  @PreAuthorize("@authorizationPolicy.canManageMaintenanceTickets(authentication)")
  @Transactional
  public TicketView close(UUID ticketId, Principal actor) {
    TicketView ticket = lockAndGet(ticketId);
    if (ticket.status() != TicketStatus.RESOLVED) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Only resolved tickets can be closed");
    }
    jdbc.update(
        """
        UPDATE maintenance_ticket
        SET status = 'CLOSED', closed_at = CURRENT_TIMESTAMP,
            updated_at = CURRENT_TIMESTAMP
        WHERE id = ?
        """,
        ticketId);
    auditEvents.record(
        actor.userId(), "MAINTENANCE_TICKET_CLOSED", "MAINTENANCE_TICKET", ticketId, "SUCCESS");
    return findById(ticketId);
  }

  private TicketView lockAndGet(UUID ticketId) {
    return jdbc.query(SELECT + " WHERE id = ? FOR UPDATE", (rs, row) -> map(rs), ticketId).stream()
        .findFirst()
        .orElseThrow(
            () ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Maintenance ticket not found"));
  }

  private TicketView findById(UUID ticketId) {
    return jdbc.query(SELECT + " WHERE id = ?", (rs, row) -> map(rs), ticketId).stream()
        .findFirst()
        .orElseThrow(
            () ->
                new ResponseStatusException(HttpStatus.NOT_FOUND, "Maintenance ticket not found"));
  }

  private void validateKiosk(UUID kioskId) {
    if (kioskId == null) {
      return;
    }
    Boolean exists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM kiosk WHERE id = ?)", Boolean.class, kioskId);
    if (!Boolean.TRUE.equals(exists)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Kiosk not found");
    }
  }

  private void validateAssignee(UUID assigneeId) {
    if (assigneeId == null) {
      return;
    }
    Boolean exists =
        jdbc.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM user_account WHERE id = ? AND status = 'ACTIVE')",
            Boolean.class,
            assigneeId);
    if (!Boolean.TRUE.equals(exists)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Active assignee not found");
    }
  }

  private static TicketView map(ResultSet rs) throws SQLException {
    return new TicketView(
        rs.getObject("id", UUID.class),
        rs.getString("title"),
        rs.getString("description"),
        rs.getObject("kiosk_id", UUID.class),
        rs.getObject("assigned_to_user_id", UUID.class),
        TicketPriority.valueOf(rs.getString("priority")),
        TicketStatus.valueOf(rs.getString("status")),
        rs.getObject("created_by_user_id", UUID.class),
        rs.getObject("resolved_by_user_id", UUID.class),
        rs.getTimestamp("resolved_at") == null ? null : rs.getTimestamp("resolved_at").toInstant(),
        rs.getTimestamp("closed_at") == null ? null : rs.getTimestamp("closed_at").toInstant(),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant());
  }

  private static String normalizeRequired(String value, String fieldName, int maxLength) {
    if (value == null || value.isBlank()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, fieldName + " cannot be blank");
    }
    String normalized = value.trim();
    if (normalized.length() > maxLength) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, fieldName + " exceeds " + maxLength + " characters");
    }
    return normalized;
  }
}
