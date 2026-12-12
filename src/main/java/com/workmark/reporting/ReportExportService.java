package com.workmark.reporting;

import com.workmark.common.exception.ApiException;
import com.workmark.security.CurrentUser;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.MultiValueMap;

import java.io.IOException;
import java.util.UUID;

@Service
class ReportExportService {
    private static final Logger log = LoggerFactory.getLogger(ReportExportService.class);
    private final ReportingService reports;
    private final ExportProperties properties;
    private final ExportWriter writer;
    private final ExportAuditService audit;
    private final ExportAuthorization authorization;
    private final ExportLimiter limiter;

    ReportExportService(ReportingService reports, ExportProperties properties, ExportWriter writer,
                        ExportAuditService audit, ExportAuthorization authorization, ExportLimiter limiter) {
        this.reports = reports;
        this.properties = properties;
        this.writer = writer;
        this.audit = audit;
        this.authorization = authorization;
        this.limiter = limiter;
    }

    void export(CurrentUser user, String token, ExportReportType type, ExportFormat format,
                MultiValueMap<String, String> filters, HttpServletResponse response) throws IOException {
        UUID requestId = UUID.randomUUID();
        long start = System.nanoTime();
        try {
            audit.record(requestId, user, type, format, ExportAuditService.Event.REQUESTED, null, null, null);
        } catch (RuntimeException exception) {
            log.error("Unable to record export request for {}", requestId);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Export could not be completed");
        }
        boolean acquired = false;
        boolean verifying = false;
        ExportBuffer buffer = null;
        try {
            limiter.acquire(user.getCompanyId());
            acquired = true;
            audit.record(requestId, user, type, format, ExportAuditService.Event.STARTED, null, elapsed(start), null);
            buffer = new ExportBuffer(properties.getMaxBytes());
            int rowLimit = format == ExportFormat.CSV ? properties.getMaxCsvRows() : properties.getMaxExcelRows();
            ReportingService.ExportSnapshot snapshot = reports.generateExport(type, user.getCompanyId(), user,
                    filters, rowLimit, properties.getMaxScopeEmployees(), properties.getQueryTimeoutSeconds(),
                    writer.generator(format, type, filters, buffer));
            audit.record(requestId, user, type, format, ExportAuditService.Event.GENERATED,
                    snapshot.rowCount(), elapsed(start), null);
            verifying = true;
            authorization.verify(token, user, type, filters, snapshot.scopedEmployees());
            verifying = false;
            response.setStatus(HttpStatus.OK.value());
            response.setContentType(format.contentType);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"workmark-" + type.name + "." + format.extension + "\"");
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("X-Export-Request-Id", requestId.toString());
            response.setContentLength(buffer.size());
            try {
                var output = response.getOutputStream();
                buffer.startTo(output);
                if (!recordAfterCommit(requestId, user, type, format, ExportAuditService.Event.DELIVERY_STARTED,
                        snapshot.rowCount(), elapsed(start), null)) {
                    throw new IOException("Unable to record export delivery");
                }
                buffer.finishTo(output);
                response.flushBuffer();
            } catch (IOException exception) {
                recordAfterCommit(requestId, user, type, format, ExportAuditService.Event.DELIVERY_INTERRUPTED,
                        snapshot.rowCount(), elapsed(start), ExportAuditService.Failure.DELIVERY);
                throw exception;
            }
            recordAfterCommit(requestId, user, type, format, ExportAuditService.Event.DELIVERY_COMPLETED,
                    snapshot.rowCount(), elapsed(start), null);
        } catch (ApiException exception) {
            ExportAuditService.Failure failure = verifying ? ExportAuditService.Failure.AUTHORIZATION
                    : exception.getStatus() == HttpStatus.PAYLOAD_TOO_LARGE ? ExportAuditService.Failure.TOO_LARGE
                    : exception.getStatus() == HttpStatus.TOO_MANY_REQUESTS
                    ? ExportAuditService.Failure.CONCURRENCY_LIMIT : ExportAuditService.Failure.VALIDATION;
            try {
                audit.record(requestId, user, type, format, ExportAuditService.Event.REJECTED,
                        null, elapsed(start), failure);
            } catch (RuntimeException auditFailure) {
                log.error("Unable to record export rejection for {}", requestId);
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Export could not be completed");
            }
            throw exception;
        } catch (RuntimeException exception) {
            log.error("Export {} failed during {}", requestId, verifying ? "authorization" : "generation");
            try {
                audit.record(requestId, user, type, format,
                        verifying ? ExportAuditService.Event.REJECTED : ExportAuditService.Event.FAILED,
                        null, elapsed(start), verifying ? ExportAuditService.Failure.AUTHORIZATION
                                : ExportAuditService.Failure.GENERATION);
            } catch (RuntimeException auditFailure) {
                log.error("Unable to record export failure for {}", requestId);
            }
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Export could not be completed");
        } finally {
            if (buffer != null) buffer.clear();
            if (acquired) limiter.release(user.getCompanyId());
        }
    }

    private boolean recordAfterCommit(UUID requestId, CurrentUser user, ExportReportType type, ExportFormat format,
                                      ExportAuditService.Event event, long rows, long duration,
                                      ExportAuditService.Failure failure) {
        try {
            audit.record(requestId, user, type, format, event, rows, duration, failure);
            return true;
        } catch (RuntimeException exception) {
            log.error("Unable to record export delivery outcome for {}", requestId);
            return false;
        }
    }

    private long elapsed(long start) {
        return Math.max(0, (System.nanoTime() - start) / 1_000_000);
    }
}
