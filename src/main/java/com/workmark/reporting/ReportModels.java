package com.workmark.reporting;

import com.workmark.common.response.PageResponse;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

public final class ReportModels {
    private ReportModels() {}

    public record Metadata(Instant generatedAt, String timeZoneId, String scope, String attribution,
                           LocalDate from, LocalDate to) {}
    public record PagedReport(Metadata metadata, PageResponse<Map<String, Object>> page) {}
    public record WorkforceReport(Metadata metadata, long total, long active, long inactive,
                                  PageResponse<Map<String, Object>> departments) {}
}
