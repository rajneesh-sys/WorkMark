package com.workmark.reporting;

import com.workmark.security.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

@Service
class ExportAuditService {
    private final JdbcTemplate jdbc;

    ExportAuditService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(UUID requestId, CurrentUser user, ExportReportType type, ExportFormat format,
                       Event event, Long rowCount, Long durationMillis, Failure failure) {
        jdbc.update("""
                insert into report_export_audit_events(id, request_id, company_id, actor_id, actor_role, report_type,
                    export_format, event_type, event_at, row_count, duration_ms, failure_code)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), requestId, user.getCompanyId(), user.getId(), user.getRole().name(), type.name,
                format.name(), event.name(), OffsetDateTime.now(ZoneOffset.UTC), rowCount, durationMillis,
                failure == null ? null : failure.name());
    }

    enum Event {
        REQUESTED, STARTED, GENERATED, REJECTED, FAILED,
        DELIVERY_STARTED, DELIVERY_COMPLETED, DELIVERY_INTERRUPTED
    }

    enum Failure { VALIDATION, TOO_LARGE, CONCURRENCY_LIMIT, AUTHORIZATION, GENERATION, DELIVERY }
}
