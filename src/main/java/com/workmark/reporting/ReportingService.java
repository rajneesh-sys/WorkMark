package com.workmark.reporting;

import com.workmark.attendance.entity.AttendanceStatus;
import com.workmark.auth.entity.UserRole;
import com.workmark.common.exception.ApiException;
import com.workmark.common.response.PageResponse;
import com.workmark.company.service.CompanyTimeZoneResolver;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.service.EmployeeAccessPolicy;
import com.workmark.leave.entity.LeaveType;
import com.workmark.security.CurrentUser;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;
import org.springframework.util.LinkedMultiValueMap;

import java.sql.Date;
import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

@Service
public class ReportingService {
    private static final Set<String> COMMON = Set.of("departmentId", "employeeId", "employmentStatus", "page", "size");
    private final NamedParameterJdbcTemplate jdbc;
    private final EmployeeAccessPolicy access;
    private final CompanyTimeZoneResolver timeZones;
    private final ReportingProperties properties;
    private final Clock clock;

    public ReportingService(NamedParameterJdbcTemplate jdbc, EmployeeAccessPolicy access,
                            CompanyTimeZoneResolver timeZones, ReportingProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.timeZones = timeZones;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ReportModels.WorkforceReport workforce(UUID companyId, CurrentUser user,
                                                   MultiValueMap<String, String> input) {
        ReportQuery query = workforceQuery(companyId, user, input);
        Context c = query.context;
        Map<String, Object> counts = jdbc.queryForMap("""
                select count(*) as total,
                       count(*) filter (where e.status = 'ACTIVE') as active,
                       count(*) filter (where e.status = 'INACTIVE') as inactive
                from employees e
                """ + c.where, c.params);
        return new ReportModels.WorkforceReport(metadata(c), number(counts, "total"), number(counts, "active"),
                number(counts, "inactive"), page(query.sql, query.order, c));
    }

    @Transactional(readOnly = true)
    public ReportModels.PagedReport report(String kind, UUID companyId, CurrentUser user,
                                            MultiValueMap<String, String> input) {
        ReportQuery query = reportQuery(kind, companyId, user, input);
        return new ReportModels.PagedReport(metadata(query.context), page(query.sql, query.order, query.context));
    }

    private ReportQuery reportQuery(String kind, UUID companyId, CurrentUser user,
                                    MultiValueMap<String, String> input) {
        boolean joining = kind.equals("joining");
        boolean attendance = kind.startsWith("attendance");
        boolean summary = kind.endsWith("summary");
        boolean records = kind.endsWith("records") || kind.equals("leave-requests");
        Set<String> extra = new HashSet<>(Set.of("from", "to"));
        if (attendance) extra.add("attendanceStatus");
        if (kind.startsWith("leave")) extra.add("leaveType");
        if (summary) extra.add("groupBy");
        if (records) extra.add("sort");
        Context c = context(companyId, user, input, extra, true, joining);
        String group = summary ? single(input, "groupBy", null) : null;
        if (summary && group == null) throw bad("groupBy is required");
        if (user.getRole() == UserRole.EMPLOYEE && "department".equals(group)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Department grouping is not available");
        }
        String sql;
        String order;
        if (joining) {
            sql = """
                    select to_char(e.joining_date, 'YYYY-MM') as "month", count(*) as "count"
                    from employees e
                    """ + c.where + " and e.joining_date between :fromDate and :toDate group by 1";
            order = " order by \"month\"";
        } else if (attendance) {
            String from = """
                    from attendance a join employees e on e.id = a.employee_id and e.company_id = a.company_id
                    left join departments d on d.id = e.department_id and d.company_id = e.company_id
                    """ + c.where + " and a.attendance_date between :fromDate and :toDate";
            String status = enumValue(input, "attendanceStatus", AttendanceStatus.class);
            if (status != null) {
                from += " and a.status = :attendanceStatus";
                c.params.addValue("attendanceStatus", status);
            }
            if (summary) {
                String key = switch (group) {
                    case "day" -> "to_char(a.attendance_date, 'YYYY-MM-DD')";
                    case "month" -> "to_char(a.attendance_date, 'YYYY-MM')";
                    case "department" -> "e.department_id::text";
                    default -> throw bad("Invalid groupBy");
                };
                sql = "select " + key + " as \"key\", "
                        + ("department".equals(group) ? "d.department_name" : "null::text") + " as \"departmentName\", "
                        + """
                        count(*) as "recordCount", count(*) filter (where a.status = 'IN_PROGRESS') as "inProgress",
                        count(*) filter (where a.status = 'PRESENT') as "present",
                        count(*) filter (where a.status = 'ABSENT') as "absent",
                        count(*) filter (where a.status = 'HALF_DAY') as "halfDay",
                        count(*) filter (where a.status = 'LATE') as "late",
                        count(*) filter (where a.status = 'ON_LEAVE') as "onLeave",
                        coalesce(sum(a.total_working_minutes) filter
                            (where a.check_out_time is not null and a.total_working_minutes is not null), 0) as "completedMinutes",
                        count(*) filter (where a.check_out_time is null or a.total_working_minutes is null) as "incompleteCount",
                        count(*) filter (where a.check_out_time is null) as "missingCheckoutCount"
                        """ + from + " group by 1, 2";
                order = " order by \"key\" nulls last";
            } else {
                sql = """
                        select a.id as "id", e.id as "employeeId", e.employee_code as "employeeCode",
                               a.attendance_date as "attendanceDate", a.check_in_time as "checkInTime",
                               a.check_out_time as "checkOutTime", a.total_working_minutes as "totalWorkingMinutes",
                               a.status as "status", e.status as "employmentStatus"
                        """ + from;
                order = order(input, Map.of("attendanceDate", "\"attendanceDate\"", "employeeId", "\"employeeId\"",
                        "status", "\"status\"", "id", "\"id\""), "attendanceDate");
            }
        } else {
            String from = leaveFrom(c);
            from += "startMonth".equals(group)
                    ? " and l.start_date between :fromDate and :toDate"
                    : " and l.start_date <= :toDate and l.end_date >= :fromDate";
            from += leaveTypeFilter(input, c);
            if (summary) {
                String key = switch (group) {
                    case "status" -> "l.status";
                    case "type" -> "l.leave_type";
                    case "department" -> "e.department_id::text";
                    case "employee" -> "e.id::text";
                    case "startMonth" -> "to_char(l.start_date, 'YYYY-MM')";
                    default -> throw bad("Invalid groupBy");
                };
                sql = "select " + key + " as \"key\", "
                        + ("department".equals(group) ? "d.department_name" : "null::text")
                        + " as \"departmentName\", count(*) as \"requestCount\" " + from + " group by 1, 2";
                order = " order by \"key\" nulls last";
            } else {
                sql = leaveRows() + from;
                order = order(input, Map.of("startDate", "\"startDate\"", "endDate", "\"endDate\"",
                        "employeeId", "\"employeeId\"", "status", "\"status\"", "id", "\"id\""), "startDate");
            }
        }
        return new ReportQuery(c, sql, order);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReportModels.UpcomingReport upcoming(UUID companyId, CurrentUser user,
                                                MultiValueMap<String, String> input) {
        Instant now = clock.instant();
        ZoneId zone = timeZones.zoneFor(companyId);
        ReportQuery query = upcomingQuery(companyId, user, input, now, zone);
        Map<String, Object> counts = jdbc.queryForMap(
                "select count(*) as requests, count(distinct \"employeeId\") as employees from ("
                        + query.sql + ") upcoming_rows", query.context.params);
        return new ReportModels.UpcomingReport(metadata(query.context, now, zone), number(counts, "requests"),
                number(counts, "employees"), page(query.sql, query.order, query.context));
    }

    private ReportQuery upcomingQuery(UUID companyId, CurrentUser user, MultiValueMap<String, String> input,
                                      Instant now, ZoneId zone) {
        Context c = context(companyId, user, input, Set.of("from", "to", "leaveType", "sort"), true, false);
        LocalDate today = LocalDate.ofInstant(now, zone);
        c.params.addValue("today", Date.valueOf(today));
        String from = leaveFrom(c) + leaveTypeFilter(input, c)
                + " and l.status = 'APPROVED' and l.start_date <= :toDate"
                + " and l.end_date >= :fromDate and l.end_date >= :today"
                + " and cast(:toDate as date) >= cast(:today as date)";
        if (!input.containsKey("employmentStatus")) from += " and e.status = 'ACTIVE'";
        String ordering = order(input, Map.of("startDate", "\"startDate\"", "endDate", "\"endDate\"",
                "employeeId", "\"employeeId\"", "id", "\"id\""), "startDate");
        String sql = leaveRows() + from;
        return new ReportQuery(c, sql, ordering);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReportModels.PendingReport pending(UUID companyId, CurrentUser user,
                                              MultiValueMap<String, String> input) {
        Instant now = clock.instant();
        ZoneId zone = timeZones.zoneFor(companyId);
        ReportQuery query = pendingQuery(companyId, user, input, now);
        Map<String, Object> counts = jdbc.queryForMap("""
                select count(*) as total,
                       count(*) filter (where "activeEmployee") as active,
                       count(*) filter (where "submittedAt" is null) as unknown
                from (
                """ + query.sql + ") pending_rows", query.context.params);
        return new ReportModels.PendingReport(metadata(query.context, now, zone), number(counts, "total"),
                number(counts, "active"), number(counts, "unknown"), page(query.sql, query.order, query.context));
    }

    private ReportQuery pendingQuery(UUID companyId, CurrentUser user, MultiValueMap<String, String> input,
                                     Instant now) {
        Context c = context(companyId, user, input, Set.of("leaveType", "sort"), false, true);
        c.params.addValue("capturedNow", now.atOffset(ZoneOffset.UTC));
        String from = leaveJoins() + """
                left join lateral (
                    select count(*) as submitted_count,
                           count(*) filter (where previous_status is null and new_status = 'PENDING') as valid_count,
                           min(action_at) as submitted_at
                    from leave_status_history h
                    where h.company_id = l.company_id and h.leave_request_id = l.id and h.action = 'SUBMITTED'
                ) h on true
                """ + c.where + leaveTypeFilter(input, c) + " and l.status = 'PENDING'";
        String valid = "h.submitted_count = 1 and h.valid_count = 1 and h.submitted_at <= :capturedNow";
        String ordering = order(input, Map.of("submittedAt", "\"submittedAt\"", "employeeId", "\"employeeId\"",
                "startDate", "\"startDate\"", "id", "\"id\""), "submittedAt");
        String sql = """
                select l.id as "id", e.id as "employeeId", e.employee_code as "employeeCode",
                       l.leave_type as "leaveType", l.start_date as "startDate", l.end_date as "endDate",
                       l.number_of_days as "numberOfDays", e.status as "employmentStatus",
                """ + " case when " + valid + " then h.submitted_at end as \"submittedAt\", "
                + " case when " + valid
                + " then floor(extract(epoch from (:capturedNow - h.submitted_at)) / 60)::bigint end as \"ageMinutes\", "
                + " (e.status = 'ACTIVE') as \"activeEmployee\" " + from;
        return new ReportQuery(c, sql, ordering);
    }

    @Transactional(readOnly = true)
    public ReportModels.PagedReport pendingSummary(UUID companyId, CurrentUser user,
                                                    MultiValueMap<String, String> input) {
        Context c = context(companyId, user, input, Set.of("leaveType", "groupBy"), false, true);
        String group = single(input, "groupBy", "");
        String key = switch (group) {
            case "department" -> "e.department_id::text";
            case "type" -> "l.leave_type";
            default -> throw bad("Invalid groupBy");
        };
        String sql = "select " + key + " as \"key\", "
                + ("department".equals(group) ? "d.department_name" : "null::text")
                + " as \"departmentName\", count(*) as \"requestCount\" "
                + leaveFrom(c) + leaveTypeFilter(input, c) + " and l.status = 'PENDING' group by 1, 2";
        return new ReportModels.PagedReport(metadata(c), page(sql, " order by \"key\" nulls last", c));
    }

    private String leaveJoins() {
        return """
                from leave_requests l join employees e on e.id = l.employee_id and e.company_id = l.company_id
                left join departments d on d.id = e.department_id and d.company_id = e.company_id
                """;
    }

    private String leaveFrom(Context c) {
        return leaveJoins() + c.where;
    }

    private String leaveTypeFilter(MultiValueMap<String, String> input, Context c) {
        String type = enumValue(input, "leaveType", LeaveType.class);
        if (type == null) return "";
        c.params.addValue("leaveType", type);
        return " and l.leave_type = :leaveType";
    }

    private String leaveRows() {
        return """
                select l.id as "id", e.id as "employeeId", e.employee_code as "employeeCode",
                       l.leave_type as "leaveType", l.start_date as "startDate", l.end_date as "endDate",
                       l.number_of_days as "numberOfDays", l.status as "status", e.status as "employmentStatus"
                """;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    ExportSnapshot generateExport(ExportReportType type, UUID companyId, CurrentUser user,
                                  MultiValueMap<String, String> input, int rowLimit,
                                  int scopeLimit, int timeoutSeconds, ExportGenerator generator) {
        if (input.containsKey("page") || input.containsKey("size") || input.containsKey("groupBy")) {
            throw bad("Pagination and grouping are not accepted for this export");
        }
        Instant now = clock.instant();
        ZoneId zone = timeZones.zoneFor(companyId);
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>(input);
        ReportQuery query = switch (type) {
            case JOINING -> reportQuery("joining", companyId, user, params);
            case ATTENDANCE -> reportQuery("attendance-records", companyId, user, params);
            case ATTENDANCE_MONTHLY -> {
                params.add("groupBy", "month");
                yield reportQuery("attendance-summary", companyId, user, params);
            }
            case LEAVE_REQUESTS -> reportQuery("leave-requests", companyId, user, params);
            case LEAVE_EMPLOYEES -> {
                params.add("groupBy", "employee");
                yield reportQuery("leave-summary", companyId, user, params);
            }
            case UPCOMING -> upcomingQuery(companyId, user, params, now, zone);
            case PENDING -> pendingQuery(companyId, user, params, now);
            case WORKFORCE -> workforceQuery(companyId, user, params);
            case DIRECTORY -> directoryQuery(companyId, user, params);
        };
        Context c = query.context;
        jdbc.queryForObject("select set_config('statement_timeout', :timeout, true)",
                new MapSqlParameterSource("timeout", (timeoutSeconds * 1000L) + "ms"), String.class);
        List<UUID> scopedEmployees = new ArrayList<>();
        String scopeWhere = c.where;
        if (type == ExportReportType.UPCOMING && !input.containsKey("employmentStatus")) {
            scopeWhere += " and e.status = 'ACTIVE'";
        }
        jdbc.execute("select e.id from employees e" + scopeWhere + " order by e.id", c.params,
                (org.springframework.jdbc.core.PreparedStatementCallback<Void>) statement -> {
                    statement.setFetchSize(100);
                    statement.setQueryTimeout(timeoutSeconds);
                    try (var rows = statement.executeQuery()) {
                        while (rows.next()) {
                            if (scopedEmployees.size() == scopeLimit) throw tooLarge();
                            scopedEmployees.add(rows.getObject(1, UUID.class));
                        }
                    }
                    return null;
                });
        Map<String, Object> totals = switch (type) {
            case WORKFORCE -> jdbc.queryForMap("""
                    select count(*) as total, count(*) filter (where e.status = 'ACTIVE') as active,
                           count(*) filter (where e.status = 'INACTIVE') as inactive
                    from employees e
                    """ + c.where, c.params);
            case UPCOMING -> jdbc.queryForMap("""
                    select count(*) as "requestCount", count(distinct "employeeId") as "employeeCount"
                    from (
                    """ + query.sql + ") export_upcoming", c.params);
            case PENDING -> jdbc.queryForMap("""
                    select count(*) as "pendingRequestCount",
                           count(*) filter (where "activeEmployee") as "activeEmployeeRequestCount",
                           count(*) filter (where "submittedAt" is null) as "unknownSubmissionCount"
                    from (
                    """ + query.sql + ") export_pending", c.params);
            default -> Map.of();
        };
        long[] count = {0};
        generator.write(metadata(c, now, zone), totals, consumer ->
                jdbc.execute(query.sql + query.order, c.params,
                        (org.springframework.jdbc.core.PreparedStatementCallback<Void>) statement -> {
                            statement.setFetchSize(100);
                            statement.setQueryTimeout(timeoutSeconds);
                            try (var rows = statement.executeQuery()) {
                                ResultSetMetaData columns = rows.getMetaData();
                                while (rows.next()) {
                                    if (count[0] == rowLimit) throw tooLarge();
                                    Map<String, Object> row = new LinkedHashMap<>();
                                    for (int i = 1; i <= columns.getColumnCount(); i++) {
                                        Object value = rows.getObject(i);
                                        row.put(columns.getColumnLabel(i), value instanceof Timestamp timestamp
                                                ? timestamp.toInstant() : value instanceof Date date
                                                ? date.toLocalDate() : value);
                                    }
                                    consumer.accept(row);
                                    count[0]++;
                                }
                            }
                            return null;
                        }));
        return new ExportSnapshot(List.copyOf(scopedEmployees), count[0]);
    }

    private ReportQuery workforceQuery(UUID companyId, CurrentUser user, MultiValueMap<String, String> input) {
        Context c = context(companyId, user, input, Set.of(), false, true);
        String sql = """
                select e.department_id as "departmentId", d.department_name as "departmentName", count(*) as "count"
                from employees e left join departments d on d.id = e.department_id and d.company_id = e.company_id
                """ + c.where + " group by e.department_id, d.department_name";
        return new ReportQuery(c, sql, " order by \"departmentName\" asc nulls last, \"departmentId\"");
    }

    private ReportQuery directoryQuery(UUID companyId, CurrentUser user, MultiValueMap<String, String> input) {
        Context c = context(companyId, user, input, Set.of("search", "sort"), false, true);
        String search = single(input, "search", "").trim();
        if (search.length() > 254) throw bad("Invalid report parameter");
        String sql = """
                select e.id as "employeeId", e.id as "id", e.employee_code as "employeeCode",
                       e.first_name as "firstName", e.last_name as "lastName",
                       e.department_id as "departmentId", e.designation as "designation",
                       e.joining_date as "joiningDate", e.status as "employmentStatus"
                from employees e
                """ + c.where;
        if (!search.isEmpty()) {
            c.params.addValue("search", search);
            sql += """
                     and (lower(e.first_name) like lower(concat('%', :search, '%'))
                       or lower(e.last_name) like lower(concat('%', :search, '%'))
                       or lower(e.email) like lower(concat('%', :search, '%'))
                       or lower(e.employee_code) like lower(concat('%', :search, '%')))
                    """;
        }
        String ordering = order(input, Map.of("employeeCode", "\"employeeCode\"", "firstName", "\"firstName\"",
                "lastName", "\"lastName\"", "designation", "\"designation\"", "joiningDate", "\"joiningDate\"",
                "status", "\"employmentStatus\"", "id", "\"id\""), "lastName");
        return new ReportQuery(c, sql, ordering);
    }

    private static ApiException tooLarge() {
        return new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Export is too large; narrow the filters");
    }

    @FunctionalInterface
    interface ExportGenerator {
        void write(ReportModels.Metadata metadata, Map<String, Object> totals, RowProducer rows);
    }

    @FunctionalInterface
    interface RowProducer {
        void writeTo(Consumer<Map<String, Object>> consumer);
    }

    record ExportSnapshot(List<UUID> scopedEmployees, long rowCount) {}

    private Context context(UUID companyId, CurrentUser user, MultiValueMap<String, String> input,
                            Set<String> extra, boolean dates, boolean staffOrManager) {
        access.requireTenant(companyId, user);
        if (user.getRole() != UserRole.COMPANY_ADMIN && user.getRole() != UserRole.HR
                && user.getRole() != UserRole.MANAGER && user.getRole() != UserRole.EMPLOYEE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You are not authorized to view reports");
        }
        if (staffOrManager && user.getRole() == UserRole.EMPLOYEE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "You are not authorized to view this report");
        }
        if ((user.getRole() == UserRole.MANAGER || user.getRole() == UserRole.EMPLOYEE)
                && user.getEmployeeId() == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Account is not linked to an employee");
        }
        Set<String> allowed = new HashSet<>(COMMON);
        allowed.addAll(extra);
        for (String key : input.keySet()) {
            if (!allowed.contains(key) || input.get(key).size() != 1) throw bad("Invalid report parameter");
        }
        int page = integer(input, "page", 0);
        int size = integer(input, "size", properties.getDefaultPageSize());
        if (page < 0 || size < 1 || size > properties.getMaxPageSize()) throw bad("Invalid page or size");
        long offset = (long) page * size;
        MapSqlParameterSource params = new MapSqlParameterSource("companyId", companyId)
                .addValue("limit", size).addValue("offset", offset);
        String scope = "COMPANY";
        String where = " where e.company_id = :companyId";
        if (user.getRole() == UserRole.MANAGER) {
            where += " and e.manager_id = :principalEmployeeId";
            params.addValue("principalEmployeeId", user.getEmployeeId());
            scope = "DIRECT_REPORTS";
        } else if (user.getRole() == UserRole.EMPLOYEE) {
            where += " and e.id = :principalEmployeeId";
            params.addValue("principalEmployeeId", user.getEmployeeId());
            scope = "SELF";
        }
        UUID employeeId = uuid(input, "employeeId");
        UUID departmentId = uuid(input, "departmentId");
        if (employeeId != null) {
            Integer count = jdbc.queryForObject("select count(*) from employees e" + where + " and e.id = :employeeId",
                    params.addValue("employeeId", employeeId), Integer.class);
            if (count == null || count == 0) throw notFound();
            where += " and e.id = :employeeId";
        }
        if (departmentId != null) {
            params.addValue("departmentId", departmentId);
            String check = scope.equals("COMPANY")
                    ? "select count(*) from departments d where d.company_id = :companyId and d.id = :departmentId"
                    : "select count(*) from employees e" + where + " and e.department_id = :departmentId";
            Integer count = jdbc.queryForObject(check, params, Integer.class);
            if (count == null || count == 0) throw notFound();
            where += " and e.department_id = :departmentId";
        }
        String employmentStatus = enumValue(input, "employmentStatus", EmployeeStatus.class);
        if (employmentStatus != null) {
            where += " and e.status = :employmentStatus";
            params.addValue("employmentStatus", employmentStatus);
        }
        LocalDate from = null;
        LocalDate to = null;
        if (dates) {
            try {
                from = LocalDate.parse(single(input, "from", ""));
                to = LocalDate.parse(single(input, "to", ""));
            } catch (java.time.DateTimeException exception) {
                throw bad("Invalid report date");
            }
            if (from.getYear() < 1 || to.getYear() > 9999) throw bad("Invalid report date range");
            long days = ChronoUnit.DAYS.between(from, to) + 1;
            if (days < 1 || days > properties.getMaxDateRangeDays()) throw bad("Invalid report date range");
            params.addValue("fromDate", Date.valueOf(from)).addValue("toDate", Date.valueOf(to));
        }
        return new Context(companyId, scope, where, params, page, size, from, to);
    }

    private ReportModels.Metadata metadata(Context c) {
        return new ReportModels.Metadata(clock.instant(), timeZones.zoneFor(c.companyId).getId(),
                c.scope, "CURRENT", c.from, c.to);
    }

    private ReportModels.Metadata metadata(Context c, Instant now, ZoneId zone) {
        return new ReportModels.Metadata(now, zone.getId(), c.scope, "CURRENT", c.from, c.to);
    }

    private PageResponse<Map<String, Object>> page(String sql, String order, Context c) {
        Long total = jdbc.queryForObject("select count(*) from (" + sql + ") report_count", c.params, Long.class);
        List<Map<String, Object>> content = new ArrayList<>();
        for (Map<String, Object> row : jdbc.queryForList(sql + order + " limit :limit offset :offset", c.params)) {
            Map<String, Object> converted = new LinkedHashMap<>();
            row.forEach((key, value) -> converted.put(key, value instanceof Timestamp timestamp ? timestamp.toInstant()
                    : value instanceof Date date ? date.toLocalDate() : value));
            content.add(converted);
        }
        if (total == null) throw new IllegalStateException("Report count query returned no result");
        long count = total;
        int pages = Math.toIntExact((count + c.size - 1) / c.size);
        return new PageResponse<>(content, c.page, c.size, count, pages, c.page == 0, c.page + 1L >= pages);
    }

    private String order(MultiValueMap<String, String> input, Map<String, String> fields, String defaultField) {
        String raw = single(input, "sort", defaultField + ",asc");
        String[] parts = raw.split(",", -1);
        if (parts.length != 2 || !fields.containsKey(parts[0])
                || !(parts[1].equalsIgnoreCase("asc") || parts[1].equalsIgnoreCase("desc"))) {
            throw bad("Invalid report sort");
        }
        return " order by " + fields.get(parts[0]) + " " + parts[1].toUpperCase(java.util.Locale.ROOT) + " nulls last"
                + (parts[0].equals("id") ? "" : ", \"id\" asc");
    }

    private static long number(Map<String, Object> map, String key) {
        return ((Number) map.get(key)).longValue();
    }

    private static String single(MultiValueMap<String, String> input, String key, String fallback) {
        return input.containsKey(key) ? input.getFirst(key) : fallback;
    }

    private static int integer(MultiValueMap<String, String> input, String key, int fallback) {
        try {
            return input.containsKey(key) ? Integer.parseInt(input.getFirst(key)) : fallback;
        } catch (NumberFormatException exception) {
            throw bad("Invalid report parameter");
        }
    }

    private static UUID uuid(MultiValueMap<String, String> input, String key) {
        try {
            return input.containsKey(key) ? UUID.fromString(input.getFirst(key)) : null;
        } catch (IllegalArgumentException exception) {
            throw bad("Invalid report parameter");
        }
    }

    private static <T extends Enum<T>> String enumValue(MultiValueMap<String, String> input, String key, Class<T> type) {
        if (!input.containsKey(key)) return null;
        try {
            return Enum.valueOf(type, input.getFirst(key)).name();
        } catch (IllegalArgumentException exception) {
            throw bad("Invalid report parameter");
        }
    }

    private static ApiException bad(String message) { return new ApiException(HttpStatus.BAD_REQUEST, message); }
    private static ApiException notFound() { return new ApiException(HttpStatus.NOT_FOUND, "Report filter not found"); }

    private record Context(UUID companyId, String scope, String where, MapSqlParameterSource params,
                           int page, int size, LocalDate from, LocalDate to) {}
    private record ReportQuery(Context context, String sql, String order) {}
}
