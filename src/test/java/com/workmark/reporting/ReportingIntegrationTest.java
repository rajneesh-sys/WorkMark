package com.workmark.reporting;

import com.workmark.testing.CloseTestContextAfterClass;
import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.company.entity.Company;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.security.CurrentUser;
import com.workmark.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.math.BigDecimal;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.jwt.secret=reporting-integration-test-secret-more-than-32-characters")
@AutoConfigureMockMvc
@Testcontainers
@CloseTestContextAfterClass
class ReportingIntegrationTest {
    @TestConfiguration
    static class FixedClockConfiguration {
        @Bean
        @Primary
        Clock reportingTestClock() {
            return Clock.fixed(Instant.parse("2026-01-03T00:30:00Z"), ZoneOffset.UTC);
        }
    }

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withInitScript("postgres-test-init.sql");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired CompanyRepository companies;
    @Autowired EmployeeRepository employees;
    @Autowired UserAccountRepository users;
    @Autowired JwtService jwt;
    @Autowired ExportProperties exportProperties;
    @Autowired ReportExportService exportService;
    @MockitoSpyBean ExportWriter exportWriter;
    @MockitoSpyBean ExportAuthorization exportAuthorization;
    @MockitoSpyBean ExportAuditService exportAudit;
    Company company;
    Employee manager;
    Employee report;
    Employee other;
    Employee foreign;
    UserAccount admin;
    UserAccount hr;
    UserAccount managerAccount;
    UserAccount employeeAccount;

    @BeforeEach
    void setUp() {
        String s = UUID.randomUUID().toString();
        company = companies.save(new Company("Company", s + "@company.test", null, null));
        Company otherCompany = companies.save(new Company("Other", s + "@other.test", null, null));
        manager = employee(company, "M" + s, null);
        report = employee(company, "R" + s, manager.getId());
        other = employee(company, "O" + s, null);
        foreign = employee(otherCompany, "F" + s, null);
        admin = account(company, "admin" + s, UserRole.COMPANY_ADMIN, null);
        hr = account(company, "hr" + s, UserRole.HR, null);
        managerAccount = account(company, "manager" + s, UserRole.MANAGER, manager.getId());
        employeeAccount = account(company, "employee" + s, UserRole.EMPLOYEE, other.getId());
        attendance(company, report);
        attendance(company, other);
        attendance(otherCompany, foreign);
        report.setStatus(EmployeeStatus.INACTIVE);
        employees.saveAndFlush(report);
    }

    private Employee employee(Company c, String code, UUID managerId) {
        return employees.saveAndFlush(new Employee(c.getId(), code, "First", "Last", code + "@employee.test",
                null, null, managerId, null, LocalDate.of(2025, 1, 1)));
    }

    private UserAccount account(Company c, String name, UserRole role, UUID employeeId) {
        UserAccount account = new UserAccount(c.getId(), name + "@user.test", "hash", role);
        account.setEmployeeId(employeeId);
        return users.saveAndFlush(account);
    }

    private void attendance(Company c, Employee e) {
        jdbc.update("""
                insert into attendance(id, company_id, employee_id, attendance_date, check_in_time, status,
                    created_at, updated_at) values (?, ?, ?, date '2026-01-02', now(), 'PRESENT', now(), now())
                """, UUID.randomUUID(), c.getId(), e.getId());
    }

    private String bearer(UserAccount account) {
        return "Bearer " + jwt.issue(new CurrentUser(account.getId(), account.getCompanyId(), account.getEmployeeId(),
                account.getEmail(), "hash", account.getRole(), account.getTokenVersion()));
    }

    private UUID leave(Employee employee, String type, String start, String end, String days, String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into leave_requests(id, company_id, employee_id, leave_type, start_date, end_date,
                    number_of_days, reason, status, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, 'private', ?, now(), now())
                """, id, employee.getCompanyId(), employee.getId(), type, java.sql.Date.valueOf(start),
                java.sql.Date.valueOf(end), new BigDecimal(days), status);
        return id;
    }

    private void submission(UUID request, String previous, String next, String time) {
        jdbc.update("""
                insert into leave_status_history(id, company_id, leave_request_id, previous_status, new_status,
                    actor_id, action, action_at, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, 'SUBMITTED', ?, now(), now())
                """, UUID.randomUUID(), company.getId(), request, previous, next, admin.getId(),
                OffsetDateTime.parse(time));
    }

    @Test
    void staffAndCurrentManagerCanReportInactiveHistoryButOperationalReadStillRejectsIt() throws Exception {
        for (UserAccount account : new UserAccount[]{admin, hr, managerAccount}) {
            mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, bearer(account))
                            .param("from", "2026-01-01").param("to", "2026-01-31")
                            .param("employeeId", report.getId().toString()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.page.totalElements").value(1))
                    .andExpect(jsonPath("$.data.page.content[0].employmentStatus").value("INACTIVE"));
        }
        mvc.perform(get("/api/v1/attendance/employee").header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("employeeId", report.getId().toString()))
                .andExpect(status().isConflict());
    }

    @Test
    void countsAndExplicitFiltersNeverExpandTenantOrManagerScope() throws Exception {
        mvc.perform(get("/api/v1/reporting/workforce/summary").header(HttpHeaders.AUTHORIZATION, bearer(managerAccount)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.active").value(0))
                .andExpect(jsonPath("$.data.inactive").value(1));
        mvc.perform(get("/api/v1/reporting/attendance/summary").header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("from", "2026-01-01").param("to", "2026-01-31").param("groupBy", "day"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.content[0].recordCount").value(1));
        for (Employee inaccessible : new Employee[]{other, foreign}) {
            mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                            .param("from", "2026-01-01").param("to", "2026-01-31")
                            .param("employeeId", inaccessible.getId().toString()))
                    .andExpect(status().isNotFound());
        }
        report.update(report.getEmployeeCode(), report.getFirstName(), report.getLastName(), report.getEmail(),
                null, null, null, null, report.getJoiningDate());
        employees.saveAndFlush(report);
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("employeeId", report.getId().toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void validatesLimitsAndDeniesUnauthorizedAndWriteRequests() throws Exception {
        String token = bearer(employeeAccount);
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2025-01-01").param("to", "2026-12-31"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-31").param("to", "2026-01-01"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31").param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31").param("sort", "email,asc"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("employeeId", report.getId().toString()))
                .andExpect(status().isNotFound());
        int before = jdbc.queryForObject("select count(*) from attendance where company_id = ?", Integer.class, company.getId());
        mvc.perform(post("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.message").value("Method not allowed"));
        assertEquals(before, jdbc.queryForObject("select count(*) from attendance where company_id = ?", Integer.class,
                company.getId()));
    }

    @Test
    void unsupportedMethodsRespectAuthenticationAndSupportedMethodsStillEnforceRoles() throws Exception {
        mvc.perform(post("/api/v1/reporting/attendance/records"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/reporting/workforce/summary")
                        .header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/reporting/attendance/records")
                        .header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount)))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string(HttpHeaders.ALLOW, org.hamcrest.Matchers.containsString("GET")))
                .andExpect(jsonPath("$.message").value("Method not allowed"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @Test
    void leaveAggregatesAndDetailsRespectSelfAndTenantScope() throws Exception {
        for (Employee employee : new Employee[]{report, other, foreign}) {
            jdbc.update("""
                    insert into leave_requests(id, company_id, employee_id, leave_type, start_date, end_date,
                        number_of_days, reason, status, created_at, updated_at)
                    values (?, ?, ?, 'SICK', date '2026-03-01', date '2026-03-01', 1, 'private',
                        'PENDING', now(), now())
                    """, UUID.randomUUID(), employee.getCompanyId(), employee.getId());
        }
        for (UserAccount account : new UserAccount[]{managerAccount, employeeAccount}) {
            String token = bearer(account);
            mvc.perform(get("/api/v1/reporting/leave/summary").header(HttpHeaders.AUTHORIZATION, token)
                            .param("from", "2026-03-01").param("to", "2026-03-01").param("groupBy", "status"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.page.content[0].requestCount").value(1));
            mvc.perform(get("/api/v1/reporting/leave/requests").header(HttpHeaders.AUTHORIZATION, token)
                            .param("from", "2026-03-01").param("to", "2026-03-01"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.page.totalElements").value(1));
        }
        mvc.perform(get("/api/v1/reporting/leave/requests").header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .param("from", "2026-03-01").param("to", "2026-03-01")
                        .param("employeeId", foreign.getId().toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void leaveAndJoiningAggregationsUseScopedCurrentAttributesAndStablePages() throws Exception {
        jdbc.update("""
                insert into leave_requests(id, company_id, employee_id, leave_type, start_date, end_date,
                    number_of_days, reason, status, created_at, updated_at)
                values (?, ?, ?, 'SICK', date '2026-01-02', date '2026-01-03', 2, 'private',
                    'APPROVED', now(), now())
                """, UUID.randomUUID(), company.getId(), report.getId());
        String token = bearer(managerAccount);
        mvc.perform(get("/api/v1/reporting/leave/summary").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31").param("groupBy", "status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.content[0].key").value("APPROVED"))
                .andExpect(jsonPath("$.data.page.content[0].requestCount").value(1));
        mvc.perform(get("/api/v1/reporting/leave/requests").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.page.content[0].employmentStatus").value("INACTIVE"))
                .andExpect(jsonPath("$.data.page.content[0].reason").doesNotExist());
        mvc.perform(get("/api/v1/reporting/workforce/joining-trend").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2025-01-01").param("to", "2025-01-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.content[0].count").value(1));
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-02-01").param("to", "2026-02-28"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(0));
    }

    @Test
    void departmentFiltersAndHistoricalGroupsStayWithinDirectReports() throws Exception {
        UUID visible = UUID.randomUUID();
        UUID hidden = UUID.randomUUID();
        jdbc.update("""
                insert into departments(id, company_id, department_name, status, created_at, updated_at)
                values (?, ?, ?, 'ACTIVE', now(), now()), (?, ?, ?, 'ACTIVE', now(), now())
                """, visible, company.getId(), "Visible-" + visible, hidden, company.getId(), "Hidden-" + hidden);
        jdbc.update("update employees set department_id = ? where id = ?", visible, report.getId());
        jdbc.update("update employees set department_id = ? where id = ?", hidden, other.getId());
        String token = bearer(managerAccount);
        mvc.perform(get("/api/v1/reporting/attendance/summary").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("groupBy", "department").param("departmentId", visible.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadata.attribution").value("CURRENT"))
                .andExpect(jsonPath("$.data.page.content[0].recordCount").value(1));
        mvc.perform(get("/api/v1/reporting/attendance/summary").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("groupBy", "department").param("departmentId", hidden.toString()))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("employmentStatus", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(0));
    }

    @Test
    void superAdminCannotAccessReportsAndEmployeeDeactivationRevokesAccess() throws Exception {
        UserAccount platform = users.saveAndFlush(new UserAccount(null, UUID.randomUUID() + "@platform.test",
                "hash", UserRole.SUPER_ADMIN));
        mvc.perform(get("/api/v1/reporting/workforce/summary").header(HttpHeaders.AUTHORIZATION, bearer(platform)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, bearer(platform)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                        .header(HttpHeaders.AUTHORIZATION, bearer(platform)).param("format", "csv")
                        .param("from", "2026-01-01").param("to", "2026-01-31"))
                .andExpect(status().isForbidden());
        String employeeToken = bearer(employeeAccount);
        jdbc.update("update employees set status = 'INACTIVE' where id = ?", other.getId());
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, employeeToken)
                        .param("from", "2026-01-01").param("to", "2026-01-31"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void filtersAndPageTotalsAreConsistentAcrossPagesAndDateLimitIsInclusive() throws Exception {
        String token = bearer(admin);
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("size", "1").param("page", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(2))
                .andExpect(jsonPath("$.data.page.totalPages").value(2))
                .andExpect(jsonPath("$.data.page.content.length()").value(1));
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("size", "1").param("page", "1").param("employmentStatus", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.page.content.length()").value(0));
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2024-01-01").param("to", "2024-12-31"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2024-01-01").param("to", "2025-01-01"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void suspensionAndAccountRevocationStillRejectTokens() throws Exception {
        String token = bearer(admin);
        jdbc.update("update companies set status = 'INACTIVE' where id = ?", company.getId());
        mvc.perform(get("/api/v1/reporting/workforce/summary").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isUnauthorized());
        jdbc.update("update companies set status = 'ARCHIVED' where id = ?", company.getId());
        mvc.perform(get("/api/v1/reporting/workforce/summary").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isUnauthorized());
        jdbc.update("update companies set status = 'ACTIVE' where id = ?", company.getId());
        jdbc.update("update user_accounts set active = false where id = ?", admin.getId());
        mvc.perform(get("/api/v1/reporting/workforce/summary").header(HttpHeaders.AUTHORIZATION, token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void upcomingUsesCompanyLocalDayAndCountsRequestsSeparatelyFromPeople() throws Exception {
        jdbc.update("update companies set time_zone_id = 'America/Los_Angeles' where id = ?", company.getId());
        report.setStatus(EmployeeStatus.ACTIVE);
        employees.saveAndFlush(report);
        leave(report, "SICK", "2026-01-01", "2026-01-02", "2", "APPROVED");
        leave(report, "CASUAL", "2026-01-03", "2026-01-04", "0.5", "APPROVED");
        leave(report, "SICK", "2026-01-05", "2026-01-05", "1", "PENDING");
        leave(report, "SICK", "2026-01-02", "2026-01-02", "1", "REJECTED");
        leave(report, "SICK", "2026-01-02", "2026-01-02", "1", "CANCELLED");
        Employee inactive = employee(company, UUID.randomUUID().toString(), null);
        inactive.setStatus(EmployeeStatus.INACTIVE);
        employees.saveAndFlush(inactive);
        leave(inactive, "SICK", "2026-01-03", "2026-01-03", "1", "APPROVED");
        leave(foreign, "SICK", "2026-01-03", "2026-01-03", "1", "APPROVED");
        String token = bearer(admin);
        mvc.perform(get("/api/v1/reporting/leave/upcoming").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-05").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadata.timeZoneId").value("America/Los_Angeles"))
                .andExpect(jsonPath("$.data.requestCount").value(2))
                .andExpect(jsonPath("$.data.employeeCount").value(1))
                .andExpect(jsonPath("$.data.page.totalElements").value(2))
                .andExpect(jsonPath("$.data.page.content[0].startDate").value("2026-01-01"))
                .andExpect(jsonPath("$.data.page.content[0].reason").doesNotExist());
        mvc.perform(get("/api/v1/reporting/leave/upcoming").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-01").param("to", "2026-01-01"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.requestCount").value(0));
        mvc.perform(get("/api/v1/reporting/leave/upcoming").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-03").param("to", "2026-01-04")
                        .param("employmentStatus", "INACTIVE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.requestCount").value(1))
                .andExpect(jsonPath("$.data.page.content[0].employmentStatus").value("INACTIVE"));
        mvc.perform(get("/api/v1/reporting/leave/upcoming").header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("from", "2026-01-03").param("to", "2026-01-04")
                        .param("leaveType", "CASUAL"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.requestCount").value(1))
                .andExpect(jsonPath("$.data.page.content[0].numberOfDays").value(0.5));
    }

    @Test
    void pendingAgeRejectsMissingAmbiguousMalformedAndFutureSubmissionHistory() throws Exception {
        UUID valid = leave(report, "SICK", "2026-01-10", "2026-01-10", "1", "PENDING");
        UUID duplicate = leave(report, "SICK", "2026-01-11", "2026-01-11", "1", "PENDING");
        leave(report, "SICK", "2026-01-12", "2026-01-12", "1", "PENDING");
        UUID future = leave(report, "CASUAL", "2026-01-13", "2026-01-13", "1", "PENDING");
        UUID malformed = leave(report, "CASUAL", "2026-01-14", "2026-01-14", "1", "PENDING");
        submission(valid, null, "PENDING", "2026-01-01T00:00:00Z");
        submission(duplicate, null, "PENDING", "2026-01-01T00:00:00Z");
        submission(duplicate, null, "PENDING", "2026-01-02T00:00:00Z");
        submission(future, null, "PENDING", "2026-01-04T00:00:00Z");
        submission(malformed, "APPROVED", "PENDING", "2026-01-01T00:00:00Z");
        leave(other, "SICK", "2026-01-10", "2026-01-10", "1", "PENDING");
        leave(foreign, "SICK", "2026-01-10", "2026-01-10", "1", "PENDING");
        String token = bearer(managerAccount);
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, token)
                        .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pendingRequestCount").value(5))
                .andExpect(jsonPath("$.data.activeEmployeeRequestCount").value(0))
                .andExpect(jsonPath("$.data.unknownSubmissionCount").value(4))
                .andExpect(jsonPath("$.data.page.totalElements").value(5))
                .andExpect(jsonPath("$.data.page.content[0].id").value(valid.toString()))
                .andExpect(jsonPath("$.data.page.content[0].ageMinutes").value(2910))
                .andExpect(jsonPath("$.data.page.content[0].activeEmployee").value(false))
                .andExpect(jsonPath("$.data.page.content[0].reason").doesNotExist());
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, token)
                        .param("sort", "submittedAt,desc").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.content[0].id").value(valid.toString()));
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, token)
                        .param("size", "1").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.content[0].submittedAt").doesNotExist())
                .andExpect(jsonPath("$.data.page.content[0].ageMinutes").doesNotExist());
        mvc.perform(get("/api/v1/reporting/leave/pending/summary").header(HttpHeaders.AUTHORIZATION, token)
                        .param("groupBy", "type"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.content[0].key").value("CASUAL"))
                .andExpect(jsonPath("$.data.page.content[0].requestCount").value(2))
                .andExpect(jsonPath("$.data.page.content[1].requestCount").value(3));
        mvc.perform(get("/api/v1/reporting/leave/pending/summary").header(HttpHeaders.AUTHORIZATION, token)
                        .param("groupBy", "department"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page.content[0].key").doesNotExist())
                .andExpect(jsonPath("$.data.page.content[0].requestCount").value(5));
        for (UserAccount staff : new UserAccount[]{admin, hr}) {
            mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, bearer(staff)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.pendingRequestCount").value(6))
                    .andExpect(jsonPath("$.data.activeEmployeeRequestCount").value(1))
                    .andExpect(jsonPath("$.data.unknownSubmissionCount").value(5));
        }
        mvc.perform(get("/api/v1/reporting/leave/summary").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-10").param("to", "2026-01-14").param("groupBy", "employee"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.content[0].requestCount").value(5));
    }

    @Test
    void newLeaveEndpointsEnforceRolesFiltersAndValidation() throws Exception {
        String managerToken = bearer(managerAccount);
        String employeeToken = bearer(employeeAccount);
        leave(other, "SICK", "2026-01-03", "2026-01-03", "1", "APPROVED");
        mvc.perform(get("/api/v1/reporting/leave/upcoming").header(HttpHeaders.AUTHORIZATION, employeeToken)
                        .param("from", "2026-01-03").param("to", "2026-01-03"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.requestCount").value(1))
                .andExpect(jsonPath("$.data.metadata.scope").value("SELF"));
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, employeeToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reporting/leave/pending/summary").header(HttpHeaders.AUTHORIZATION, employeeToken)
                        .param("groupBy", "department")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, managerToken)
                        .param("employeeId", other.getId().toString())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/reporting/leave/upcoming").header(HttpHeaders.AUTHORIZATION, managerToken)
                        .param("from", "2026-01-03").param("to", "2026-01-03")
                        .param("employeeId", foreign.getId().toString())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, managerToken)
                        .param("sort", "reason,asc")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, managerToken)
                        .param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reporting/leave/upcoming").header(HttpHeaders.AUTHORIZATION, employeeToken)
                        .param("from", "2026-01-04").param("to", "2026-01-03")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reporting/leave/upcoming").header(HttpHeaders.AUTHORIZATION, employeeToken)
                        .param("from", "2025-01-01").param("to", "2026-01-02")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.pendingRequestCount").value(0))
                .andExpect(jsonPath("$.data.unknownSubmissionCount").value(0))
                .andExpect(jsonPath("$.data.page.content.length()").value(0));
        UUID department = UUID.randomUUID();
        jdbc.update("""
                insert into departments(id, company_id, department_name, status, created_at, updated_at)
                values (?, ?, ?, 'ACTIVE', now(), now())
                """, department, company.getId(), "Other-" + department);
        jdbc.update("update employees set department_id = ? where id = ?", department, other.getId());
        mvc.perform(get("/api/v1/reporting/leave/pending/summary").header(HttpHeaders.AUTHORIZATION, managerToken)
                        .param("groupBy", "department").param("departmentId", department.toString()))
                .andExpect(status().isNotFound());
        report.update(report.getEmployeeCode(), report.getFirstName(), report.getLastName(), report.getEmail(),
                null, null, null, null, report.getJoiningDate());
        employees.saveAndFlush(report);
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, managerToken)
                        .param("employeeId", report.getId().toString())).andExpect(status().isNotFound());
        jdbc.update("update companies set status = 'INACTIVE' where id = ?", company.getId());
        mvc.perform(get("/api/v1/reporting/leave/upcoming").header(HttpHeaders.AUTHORIZATION, employeeToken)
                        .param("from", "2026-01-03").param("to", "2026-01-03"))
                .andExpect(status().isUnauthorized());
        jdbc.update("update companies set status = 'ARCHIVED' where id = ?", company.getId());
        mvc.perform(get("/api/v1/reporting/leave/pending").header(HttpHeaders.AUTHORIZATION, managerToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void csvExportUsesReportScopeAndRecordsAuditEvents() throws Exception {
        MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                        .header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andReturn().getResponse();
        String content = response.getContentAsString(StandardCharsets.UTF_8);
        org.junit.jupiter.api.Assertions.assertTrue(content.contains(report.getEmployeeCode()));
        org.junit.jupiter.api.Assertions.assertFalse(content.contains(other.getEmployeeCode()));
        org.junit.jupiter.api.Assertions.assertTrue(content.contains("departmentAttribution,CURRENT"));
        UUID requestId = UUID.fromString(response.getHeader("X-Export-Request-Id"));
        assertEquals(5, jdbc.queryForObject("select count(*) from report_export_audit_events where request_id = ?",
                Integer.class, requestId));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from report_export_audit_events where request_id = ? and event_type = 'GENERATED'
                  and company_id = ? and actor_id = ? and row_count = 1
                """, Integer.class, requestId, company.getId(), managerAccount.getId()));
    }

    @Test
    void xlsxExportIsReadableAndContainsScopedRows() throws Exception {
        MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                        .header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("format", "xlsx").param("from", "2026-01-01").param("to", "2026-01-31"))
                .andExpect(status().isOk()).andReturn().getResponse();
        try (var workbook = org.apache.poi.ss.usermodel.WorkbookFactory.create(
                new ByteArrayInputStream(response.getContentAsByteArray()))) {
            var sheet = workbook.getSheet("Report");
            org.junit.jupiter.api.Assertions.assertNotNull(sheet);
            boolean found = false;
            for (var row : sheet) {
                for (var cell : row) {
                    if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING
                            && cell.getStringCellValue().equals(report.getEmployeeCode())) found = true;
                    org.junit.jupiter.api.Assertions.assertNotEquals(org.apache.poi.ss.usermodel.CellType.FORMULA,
                            cell.getCellType());
                }
            }
            org.junit.jupiter.api.Assertions.assertTrue(found);
        }
    }

    @Test
    void exportRejectsUnauthorizedFormatsAndFilters() throws Exception {
        String token = bearer(employeeAccount);
        mvc.perform(get("/api/v1/reporting/exports/leave-pending").header(HttpHeaders.AUTHORIZATION, token)
                        .param("format", "csv")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reporting/exports/attendance-records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("employeeId", foreign.getId().toString())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/reporting/exports/not-a-report").header(HttpHeaders.AUTHORIZATION, token)
                        .param("format", "csv")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/reporting/exports/attendance-records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("format", "pdf")).andExpect(status().isBadRequest());
    }

    @Test
    void revokedDirectReportRejectsWholeExportWithoutReportBytes() throws Exception {
        MockHttpServletResponse response = exportWithConcurrentChange(
                () -> jdbc.update("update employees set manager_id = null where id = ?", report.getId()));
        assertEquals(403, response.getStatus());
        org.junit.jupiter.api.Assertions.assertFalse(response.getContentAsString().contains(report.getEmployeeCode()));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from report_export_audit_events where company_id = ? and event_type = 'REJECTED'
                and failure_code = 'AUTHORIZATION'
                """, Integer.class, company.getId()));
    }

    @Test
    void newDirectReportDoesNotExpandInitiallyAuthorizedExport() throws Exception {
        MockHttpServletResponse response = exportWithConcurrentChange(
                () -> jdbc.update("update employees set manager_id = ? where id = ?", manager.getId(), other.getId()));
        assertEquals(200, response.getStatus());
        String content = response.getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(content.contains(report.getEmployeeCode()));
        org.junit.jupiter.api.Assertions.assertFalse(content.contains(other.getEmployeeCode()));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "inactive", "employee-inactive", "role", "revoked", "suspended", "archived"})
    void currentSecurityStateIsRevalidatedBeforeExportDelivery(String change) throws Exception {
        MockHttpServletResponse response = exportWithConcurrentChange(() -> {
            switch (change) {
                case "inactive" -> jdbc.update("update user_accounts set active = false where id = ?", managerAccount.getId());
                case "employee-inactive" -> jdbc.update("update employees set status = 'INACTIVE' where id = ?",
                        manager.getId());
                case "role" -> jdbc.update("update user_accounts set role = 'HR' where id = ?", managerAccount.getId());
                case "revoked" -> jdbc.update("update user_accounts set token_version = token_version + 1 where id = ?",
                        managerAccount.getId());
                case "suspended" -> jdbc.update("update companies set status = 'INACTIVE' where id = ?", company.getId());
                case "archived" -> jdbc.update("update companies set status = 'ARCHIVED' where id = ?", company.getId());
                default -> throw new IllegalStateException(change);
            }
        });
        assertEquals(403, response.getStatus());
        org.junit.jupiter.api.Assertions.assertFalse(response.getContentAsString().contains(report.getEmployeeCode()));
        org.junit.jupiter.api.Assertions.assertFalse(response.getContentAsString().contains("reportType,"));
        org.junit.jupiter.api.Assertions.assertNull(response.getHeader(HttpHeaders.CONTENT_DISPOSITION));
    }

    private MockHttpServletResponse exportWithConcurrentChange(Runnable change) throws Exception {
        return exportWithConcurrentChange(bearer(managerAccount), change);
    }

    private MockHttpServletResponse exportWithConcurrentChange(String token, Runnable change) throws Exception {
        CountDownLatch generating = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(invocation -> {
            ReportingService.ExportGenerator original = (ReportingService.ExportGenerator) invocation.callRealMethod();
            return (ReportingService.ExportGenerator) (metadata, totals, rows) ->
                    original.write(metadata, totals, consumer -> {
                        generating.countDown();
                        try {
                            if (!resume.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Export gate timed out");
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                        rows.writeTo(consumer);
                    });
        }).when(exportWriter).generator(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        CompletableFuture<MockHttpServletResponse> result = CompletableFuture.supplyAsync(() -> {
            try {
                return mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                                .header(HttpHeaders.AUTHORIZATION, token)
                                .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                        .andReturn().getResponse();
            } catch (Exception exception) {
                throw new java.util.concurrent.CompletionException(exception);
            }
        });
        try {
            org.junit.jupiter.api.Assertions.assertTrue(generating.await(20, TimeUnit.SECONDS));
            change.run();
        } finally {
            resume.countDown();
        }
        return result.get(30, TimeUnit.SECONDS);
    }

    @Test
    void expiredJwtIsRecheckedBeforeDelivery() throws Exception {
        Instant expires = Instant.now().plusSeconds(3);
        String secret = "reporting-integration-test-secret-more-than-32-characters";
        String token = "Bearer " + io.jsonwebtoken.Jwts.builder().subject(managerAccount.getId().toString())
                .claim("ver", managerAccount.getTokenVersion()).issuer("workmark").audience().add("workmark-api").and()
                .issuedAt(java.util.Date.from(Instant.now())).expiration(java.util.Date.from(expires))
                .signWith(io.jsonwebtoken.security.Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();
        MockHttpServletResponse response = exportWithConcurrentChange(token, () ->
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(8))
                        .until(() -> Instant.now().isAfter(expires.plusSeconds(1))));
        assertEquals(403, response.getStatus());
        org.junit.jupiter.api.Assertions.assertFalse(response.getContentAsString().contains(report.getEmployeeCode()));
    }

    @Test
    void unavailableAuthorizationOrAuditFailsBeforeReportBytes() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("test"))
                .when(exportAuthorization).verify(org.mockito.ArgumentMatchers.anyString(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                        .header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        org.junit.jupiter.api.Assertions.assertFalse(response.getContentAsString().contains(report.getEmployeeCode()));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from report_export_audit_events where company_id = ? and event_type = 'REJECTED'
                  and failure_code = 'AUTHORIZATION'
                """, Integer.class, company.getId()));
    }

    @Test
    void auditFailureBeforeDeliveryPreventsReportBytes() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("test"))
                .when(exportAudit).record(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.eq(ExportAuditService.Event.GENERATED),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.isNull());
        MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                        .header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        org.junit.jupiter.api.Assertions.assertFalse(response.getContentAsString().contains(report.getEmployeeCode()));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from report_export_audit_events where company_id = ? and event_type = 'FAILED'
                """, Integer.class, company.getId()));
    }

    @Test
    void initialAuditFailureReturnsServiceUnavailableWithoutReportBytes() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("test"))
                .when(exportAudit).record(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.eq(ExportAuditService.Event.REQUESTED),
                        org.mockito.ArgumentMatchers.isNull(), org.mockito.ArgumentMatchers.isNull(),
                        org.mockito.ArgumentMatchers.isNull());
        MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                        .header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                .andExpect(status().isServiceUnavailable()).andReturn().getResponse();
        org.junit.jupiter.api.Assertions.assertFalse(response.getContentAsString().contains(report.getEmployeeCode()));
    }

    @Test
    void deliveryAuditFailureStopsAfterFirstByteAndRecordsInterruption() throws Exception {
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("test"))
                .when(exportAudit).record(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.eq(ExportAuditService.Event.DELIVERY_STARTED),
                        org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.isNull());
        var current = new CurrentUser(admin.getId(), admin.getCompanyId(), admin.getEmployeeId(),
                admin.getEmail(), "hash", admin.getRole(), admin.getTokenVersion());
        var filters = new org.springframework.util.LinkedMultiValueMap<String, String>();
        filters.add("from", "2026-01-01");
        filters.add("to", "2026-01-31");
        var response = new MockHttpServletResponse();
        org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class,
                () -> exportService.export(current, bearer(admin).substring(7), ExportReportType.ATTENDANCE,
                        ExportFormat.CSV, filters, response));
        assertEquals(1, response.getContentAsByteArray().length);
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from report_export_audit_events where request_id = ? and event_type = 'DELIVERY_INTERRUPTED'
                """, Integer.class, UUID.fromString(response.getHeader("X-Export-Request-Id"))));
    }

    @Test
    void exportEnforcesActualRowAndByteLimitsWithoutPartialFiles() throws Exception {
        int oldRows = exportProperties.getMaxCsvRows();
        int oldBytes = exportProperties.getMaxBytes();
        try {
            exportProperties.setMaxCsvRows(1);
            mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                            .header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                            .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                    .andExpect(status().isOk());
            MockHttpServletResponse tooMany = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                            .header(HttpHeaders.AUTHORIZATION, bearer(admin))
                            .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                    .andExpect(status().isPayloadTooLarge()).andReturn().getResponse();
            org.junit.jupiter.api.Assertions.assertFalse(tooMany.getContentAsString().contains(report.getEmployeeCode()));
            exportProperties.setMaxCsvRows(oldRows);
            exportProperties.setMaxBytes(32);
            mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                            .header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                            .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                    .andExpect(status().isPayloadTooLarge());
        } finally {
            exportProperties.setMaxCsvRows(oldRows);
            exportProperties.setMaxBytes(oldBytes);
        }
    }

    @Test
    void xlsxRejectsExcessRowsAndDoesNotCreatePoiTemporaryFiles() throws Exception {
        int oldRows = exportProperties.getMaxExcelRows();
        org.apache.poi.util.TempFile.setTempFileCreationStrategy(new org.apache.poi.util.TempFileCreationStrategy() {
            public java.io.File createTempFile(String prefix, String suffix) throws java.io.IOException {
                throw new java.io.IOException("Temporary files are forbidden");
            }
            public java.io.File createTempDirectory(String prefix) throws java.io.IOException {
                throw new java.io.IOException("Temporary directories are forbidden");
            }
        });
        try {
            exportProperties.setMaxExcelRows(1);
            mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                            .header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                            .param("format", "xlsx").param("from", "2026-01-01").param("to", "2026-01-31"))
                    .andExpect(status().isOk());
            MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                            .header(HttpHeaders.AUTHORIZATION, bearer(admin))
                            .param("format", "xlsx").param("from", "2026-01-01").param("to", "2026-01-31"))
                    .andExpect(status().isPayloadTooLarge()).andReturn().getResponse();
            org.junit.jupiter.api.Assertions.assertFalse(response.getContentAsString().contains(report.getEmployeeCode()));
        } finally {
            org.apache.poi.util.TempFile.setTempFileCreationStrategy(
                    new org.apache.poi.util.DefaultTempFileCreationStrategy());
            exportProperties.setMaxExcelRows(oldRows);
        }
    }

    @Test
    void spreadsheetTextIsSafeAndUnicodeAndNumbersArePreserved() throws Exception {
        jdbc.update("update employees set first_name = ?, last_name = ? where id = ?",
                "  =SUM(1,1)", "\t@unicode-\u03a9", report.getId());
        String token = bearer(admin);
        MockHttpServletResponse csv = mvc.perform(get("/api/v1/reporting/exports/employee-directory")
                        .header(HttpHeaders.AUTHORIZATION, token).param("format", "csv")
                        .param("employeeId", report.getId().toString()))
                .andExpect(status().isOk()).andReturn().getResponse();
        try (var parser = org.apache.commons.csv.CSVFormat.DEFAULT.parse(
                new java.io.StringReader(csv.getContentAsString(StandardCharsets.UTF_8)))) {
            boolean safeFirst = false;
            boolean safeLast = false;
            for (var record : parser) {
                for (String value : record) {
                    if (value.equals("'  =SUM(1,1)")) safeFirst = true;
                    if (value.equals("'\t@unicode-\u03a9")) safeLast = true;
                }
            }
            org.junit.jupiter.api.Assertions.assertTrue(safeFirst && safeLast);
        }
        MockHttpServletResponse excel = mvc.perform(get("/api/v1/reporting/exports/employee-directory")
                        .header(HttpHeaders.AUTHORIZATION, token).param("format", "xlsx")
                        .param("employeeId", report.getId().toString()))
                .andExpect(status().isOk()).andReturn().getResponse();
        try (var workbook = org.apache.poi.ss.usermodel.WorkbookFactory.create(
                new ByteArrayInputStream(excel.getContentAsByteArray()))) {
            boolean exact = false;
            for (var row : workbook.getSheet("Report")) {
                for (var cell : row) {
                    org.junit.jupiter.api.Assertions.assertNotEquals(org.apache.poi.ss.usermodel.CellType.FORMULA,
                            cell.getCellType());
                    if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING
                            && cell.getStringCellValue().equals("  =SUM(1,1)")) exact = true;
                }
            }
            org.junit.jupiter.api.Assertions.assertTrue(exact);
        }
    }

    @Test
    void concurrentExportsAreRejectedWhilePermitsAreHeld() throws Exception {
        CountDownLatch generating = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(invocation -> {
            ReportingService.ExportGenerator original = (ReportingService.ExportGenerator) invocation.callRealMethod();
            return (ReportingService.ExportGenerator) (metadata, totals, rows) ->
                    original.write(metadata, totals, consumer -> {
                        generating.countDown();
                        try {
                            if (!resume.await(20, TimeUnit.SECONDS)) throw new IllegalStateException("Export gate timed out");
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                        rows.writeTo(consumer);
                    });
        }).when(exportWriter).generator(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        String token = bearer(admin);
        java.util.function.Supplier<MockHttpServletResponse> request = () -> {
            try {
                return mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                                .header(HttpHeaders.AUTHORIZATION, token)
                                .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                        .andReturn().getResponse();
            } catch (Exception exception) {
                throw new java.util.concurrent.CompletionException(exception);
            }
        };
        CompletableFuture<MockHttpServletResponse> first = CompletableFuture.supplyAsync(request);
        CompletableFuture<MockHttpServletResponse> second = CompletableFuture.supplyAsync(request);
        try {
            org.junit.jupiter.api.Assertions.assertTrue(generating.await(20, TimeUnit.SECONDS));
            assertEquals(429, request.get().getStatus());
        } finally {
            resume.countDown();
        }
        int firstStatus = first.get(30, TimeUnit.SECONDS).getStatus();
        int secondStatus = second.get(30, TimeUnit.SECONDS).getStatus();
        assertEquals(1L, java.util.stream.Stream.of(firstStatus, secondStatus)
                .filter(status -> status == 200).count());
        assertEquals(1L, java.util.stream.Stream.of(firstStatus, secondStatus)
                .filter(status -> status == 429).count());
    }

    @Test
    void attendanceStatusFlowsThroughReportsExportsAndAuditedCorrections() throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into attendance(id, company_id, employee_id, attendance_date, check_in_time, status,
                    created_at, updated_at) values (?, ?, ?, date '2026-01-02',
                    timestamptz '2026-01-02 08:00:00+00', 'IN_PROGRESS', now(), now())
                """, id, company.getId(), manager.getId());
        String token = bearer(admin);
        mvc.perform(get("/api/v1/reporting/attendance/summary").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-02").param("to", "2026-01-02").param("groupBy", "day")
                        .param("employeeId", manager.getId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.content[0].inProgress").value(1))
                .andExpect(jsonPath("$.data.page.content[0].present").value(0));
        for (String format : new String[]{"csv", "xlsx"}) {
            MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/attendance-monthly")
                            .header(HttpHeaders.AUTHORIZATION, token).param("format", format)
                            .param("from", "2026-01-01").param("to", "2026-01-31")
                            .param("employeeId", manager.getId().toString()))
                    .andExpect(status().isOk()).andReturn().getResponse();
            if (format.equals("csv")) {
                org.junit.jupiter.api.Assertions.assertTrue(
                        response.getContentAsString().contains("2026-01,1,1,0,0,0,0,0"));
            } else {
                try (var workbook = org.apache.poi.ss.usermodel.WorkbookFactory.create(
                        new ByteArrayInputStream(response.getContentAsByteArray()))) {
                    var sheet = workbook.getSheet("Report");
                    boolean found = false;
                    for (var row : sheet) {
                        if (row.getCell(0) != null && row.getCell(0).getCellType()
                                == org.apache.poi.ss.usermodel.CellType.STRING
                                && row.getCell(0).getStringCellValue().equals("2026-01")) {
                            assertEquals(1, (int) row.getCell(2).getNumericCellValue());
                            assertEquals(0, (int) row.getCell(3).getNumericCellValue());
                            found = true;
                        }
                    }
                    org.junit.jupiter.api.Assertions.assertTrue(found);
                }
            }
        }
        String body = """
                {"attendanceDate":"2026-01-02","checkInTime":"2026-01-02T08:00:00Z",
                 "checkOutTime":"2026-01-02T11:00:00Z","status":"PRESENT","reason":"Correction"}
                """;
        mvc.perform(post("/api/v1/attendance/{id}/corrections", id).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/attendance/{id}/corrections", id)
                        .header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(body.replace("PRESENT", "ABSENT")))
                .andExpect(status().isForbidden());
        UUID foreignAttendance = jdbc.queryForObject("select id from attendance where employee_id = ?",
                UUID.class, foreign.getId());
        mvc.perform(post("/api/v1/attendance/{id}/corrections", foreignAttendance)
                        .header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(body.replace("PRESENT", "ABSENT")))
                .andExpect(status().isNotFound());
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from attendance_corrections where attendance_id = ?", Integer.class, id));
        mvc.perform(post("/api/v1/attendance/{id}/corrections", id).header(HttpHeaders.AUTHORIZATION, bearer(hr))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(body.replace("PRESENT", "HALF_DAY")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("HALF_DAY"))
                .andExpect(jsonPath("$.data.totalWorkingMinutes").value(180));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from attendance_corrections where attendance_id = ?
                and original_status = 'IN_PROGRESS' and corrected_status = 'HALF_DAY'
                and corrected_by = ? and corrected_working_minutes = 180
                """, Integer.class, id, hr.getId()));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.update("update attendance_corrections set reason = 'changed' where attendance_id = ?", id));
        mvc.perform(get("/api/v1/reporting/attendance/summary").header(HttpHeaders.AUTHORIZATION, token)
                        .param("from", "2026-01-02").param("to", "2026-01-02").param("groupBy", "day")
                        .param("employeeId", manager.getId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.content[0].inProgress").value(0))
                .andExpect(jsonPath("$.data.page.content[0].halfDay").value(1));
        for (String format : new String[]{"csv", "xlsx"}) {
            MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                            .header(HttpHeaders.AUTHORIZATION, token).param("format", format)
                            .param("from", "2026-01-02").param("to", "2026-01-02")
                            .param("employeeId", manager.getId().toString()))
                    .andExpect(status().isOk()).andReturn().getResponse();
            if (format.equals("csv")) {
                org.junit.jupiter.api.Assertions.assertTrue(response.getContentAsString().contains("HALF_DAY"));
            } else {
                try (var workbook = org.apache.poi.ss.usermodel.WorkbookFactory.create(
                        new ByteArrayInputStream(response.getContentAsByteArray()))) {
                    boolean found = false;
                    for (var row : workbook.getSheet("Report")) {
                        for (var cell : row) {
                            if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING
                                    && cell.getStringCellValue().equals("HALF_DAY")) found = true;
                        }
                    }
                    org.junit.jupiter.api.Assertions.assertTrue(found);
                }
            }
        }
    }

    @Test
    void concurrentCheckoutCommitsOnlyOnce() throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into attendance(id, company_id, employee_id, attendance_date, check_in_time, status,
                    created_at, updated_at) values (?, ?, ?, date '2026-01-02',
                    timestamptz '2026-01-02 20:00:00+00', 'IN_PROGRESS', now(), now())
                """, id, company.getId(), manager.getId());
        CountDownLatch start = new CountDownLatch(1);
        java.util.concurrent.Callable<Integer> checkout = () -> {
            start.await();
            return mvc.perform(post("/api/v1/attendance/check-out")
                            .header(HttpHeaders.AUTHORIZATION, bearer(admin))
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content("{\"employeeId\":\"" + manager.getId() + "\"}"))
                    .andReturn().getResponse().getStatus();
        };
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(checkout);
            var second = executor.submit(checkout);
            start.countDown();
            var statuses = java.util.List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));
            assertEquals(1, statuses.stream().filter(code -> code == 200).count());
            assertEquals(1, statuses.stream().filter(code -> code == 404 || code == 409).count());
            assertEquals("PRESENT", jdbc.queryForObject("select status from attendance where id = ?", String.class, id));
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void legacyOpenPresentRecordsAreCheckedOutByDurationWithinTenant() throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into attendance(id, company_id, employee_id, attendance_date, check_in_time, status,
                    created_at, updated_at) values (?, ?, ?, date '2026-01-02',
                    timestamptz '2026-01-02 21:30:00+00', 'PRESENT', now(), now())
                """, id, company.getId(), manager.getId());
        jdbc.update("""
                update attendance set attendance_date = date '2025-12-20',
                    check_in_time = timestamptz '2025-12-20 21:29:59+00'
                where company_id = ? and employee_id = ?
                """, company.getId(), other.getId());
        String managerRequest = "{\"employeeId\":\"" + manager.getId() + "\"}";
        mvc.perform(get("/api/v1/attendance/open").header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PRESENT"))
                .andExpect(jsonPath("$.data.attendanceDate").value("2025-12-20"));
        mvc.perform(get("/api/v1/attendance/open").header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount))
                        .param("employeeId", manager.getId().toString())).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/attendance/open").header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .param("employeeId", foreign.getId().toString())).andExpect(status().isNotFound());
        report.setStatus(EmployeeStatus.ACTIVE);
        employees.saveAndFlush(report);
        mvc.perform(get("/api/v1/attendance/open").header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("employeeId", report.getId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.employeeId").value(report.getId().toString()));
        mvc.perform(get("/api/v1/attendance/open").header(HttpHeaders.AUTHORIZATION, bearer(managerAccount))
                        .param("employeeId", other.getId().toString())).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/attendance/check-in")
                        .header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount))).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/attendance/check-out")
                        .header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(managerRequest))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/attendance/check-out")
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"employeeId\":\"" + foreign.getId() + "\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/attendance/check-out")
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(managerRequest))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("ABSENT"))
                .andExpect(jsonPath("$.data.totalWorkingMinutes").value(180));
        mvc.perform(post("/api/v1/attendance/check-out")
                        .header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PRESENT"));
        mvc.perform(get("/api/v1/attendance/open").header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data").doesNotExist());
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from attendance_corrections where attendance_id = ?", Integer.class, id));
        assertEquals("ABSENT", jdbc.queryForObject("select status from attendance where id = ?", String.class, id));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from attendance where employee_id = ? and status = 'PRESENT' and check_out_time is null",
                Integer.class, foreign.getId()));
    }

    @Test
    void correctedPresentStatusMatchesPersistedElapsedDuration() throws Exception {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into attendance(id, company_id, employee_id, attendance_date, check_in_time, status,
                    created_at, updated_at) values (?, ?, ?, date '2026-01-02',
                    timestamptz '2026-01-02 08:00:00+00', 'IN_PROGRESS', now(), now())
                """, id, company.getId(), manager.getId());
        String invalidBody = """
                {"attendanceDate":"2026-01-02","checkInTime":"2026-01-02T08:00:00Z",
                 "checkOutTime":"2026-01-02T11:00:00.000000001Z","status":"PRESENT","reason":"Correction"}
                """;
        mvc.perform(post("/api/v1/attendance/{id}/corrections", id)
                        .header(HttpHeaders.AUTHORIZATION, bearer(hr))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(invalidBody))
                .andExpect(status().isBadRequest());
        String body = """
                {"attendanceDate":"2026-01-02","checkInTime":"2026-01-02T08:00:00.123456789Z",
                 "checkOutTime":"2026-01-02T11:00:00.123457001Z","status":"PRESENT","reason":"Correction"}
                """;
        mvc.perform(post("/api/v1/attendance/{id}/corrections", id)
                        .header(HttpHeaders.AUTHORIZATION, bearer(hr))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.checkInTime").value("2026-01-02T08:00:00.123456Z"))
                .andExpect(jsonPath("$.data.checkOutTime").value("2026-01-02T11:00:00.123457Z"));
        assertEquals(Boolean.TRUE, jdbc.queryForObject("""
                select check_out_time - check_in_time > interval '3 hours'
                from attendance where id = ?
                """, Boolean.class, id));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from attendance a join attendance_corrections c on c.attendance_id = a.id
                where a.id = ? and a.check_in_time = c.corrected_check_in_time
                and a.check_out_time = c.corrected_check_out_time and c.corrected_status = a.status
                """, Integer.class, id));
        mvc.perform(get("/api/v1/reporting/attendance/records").header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .param("from", "2026-01-02").param("to", "2026-01-02")
                        .param("employeeId", manager.getId().toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.content[0].status").value("PRESENT"));
        for (String format : new String[]{"csv", "xlsx"}) {
            MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                            .header(HttpHeaders.AUTHORIZATION, bearer(admin)).param("format", format)
                            .param("from", "2026-01-02").param("to", "2026-01-02")
                            .param("employeeId", manager.getId().toString()))
                    .andExpect(status().isOk()).andReturn().getResponse();
            if (format.equals("csv")) {
                org.junit.jupiter.api.Assertions.assertTrue(response.getContentAsString().contains("PRESENT"));
                org.junit.jupiter.api.Assertions.assertTrue(response.getContentAsString().contains("2026-01-02T08:00:00.123456Z"));
                org.junit.jupiter.api.Assertions.assertTrue(response.getContentAsString().contains("2026-01-02T11:00:00.123457Z"));
            } else {
                try (var workbook = org.apache.poi.ss.usermodel.WorkbookFactory.create(
                        new ByteArrayInputStream(response.getContentAsByteArray()))) {
                    boolean found = false, foundIn = false, foundOut = false;
                    for (var row : workbook.getSheet("Report")) {
                        for (var cell : row) {
                            if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING
                                    && cell.getStringCellValue().equals("PRESENT")) found = true;
                            if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING
                                    && cell.getStringCellValue().equals("2026-01-02T08:00:00.123456Z")) foundIn = true;
                            if (cell.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING
                                    && cell.getStringCellValue().equals("2026-01-02T11:00:00.123457Z")) foundOut = true;
                        }
                    }
                    org.junit.jupiter.api.Assertions.assertTrue(found);
                    org.junit.jupiter.api.Assertions.assertTrue(foundIn);
                    org.junit.jupiter.api.Assertions.assertTrue(foundOut);
                }
            }
        }
        String statusOnly = """
                {"attendanceDate":"2026-01-02","checkInTime":"2026-01-02T08:00:00.123456Z",
                 "checkOutTime":"2026-01-02T11:00:00.123457Z","status":"ABSENT","reason":"Status review"}
                """;
        mvc.perform(post("/api/v1/attendance/{id}/corrections", id)
                        .header(HttpHeaders.AUTHORIZATION, bearer(hr))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(statusOnly))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.checkInTime").value("2026-01-02T08:00:00.123456Z"))
                .andExpect(jsonPath("$.data.checkOutTime").value("2026-01-02T11:00:00.123457Z"));
        assertEquals(1, jdbc.queryForObject("""
                select count(*) from attendance_corrections where attendance_id = ? and corrected_status = 'ABSENT'
                and original_check_in_time = corrected_check_in_time
                and original_check_out_time = corrected_check_out_time
                """, Integer.class, id));
    }

    @Test
    void allSupportedReportsExportAndSelfScopeRemainsRestricted() throws Exception {
        leave(report, "SICK", "2026-01-03", "2026-01-04", "2", "APPROVED");
        leave(report, "CASUAL", "2026-01-10", "2026-01-10", "1", "PENDING");
        for (String type : new String[]{"workforce-summary", "employee-directory", "joining-trend",
                "attendance-records", "attendance-monthly", "leave-requests", "leave-employees",
                "leave-upcoming", "leave-pending"}) {
            var request = get("/api/v1/reporting/exports/" + type).header(HttpHeaders.AUTHORIZATION, bearer(admin))
                    .param("format", "csv");
            if (!type.equals("workforce-summary") && !type.equals("employee-directory") && !type.equals("leave-pending")) {
                request.param("from", "2026-01-01").param("to", "2026-01-31");
            }

            MockHttpServletResponse response = mvc.perform(request).andExpect(status().isOk())
                    .andReturn().getResponse();
            org.junit.jupiter.api.Assertions.assertTrue(response.getContentAsString().contains("reportType," + type));
        }
        MockHttpServletResponse self = mvc.perform(get("/api/v1/reporting/exports/attendance-records")
                        .header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount))
                        .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31"))
                .andExpect(status().isOk()).andReturn().getResponse();
        org.junit.jupiter.api.Assertions.assertTrue(self.getContentAsString().contains(other.getEmployeeCode()));
        org.junit.jupiter.api.Assertions.assertFalse(self.getContentAsString().contains(report.getEmployeeCode()));
        mvc.perform(get("/api/v1/reporting/exports/employee-directory")
                        .header(HttpHeaders.AUTHORIZATION, bearer(employeeAccount)).param("format", "csv"))
                .andExpect(status().isForbidden());
    }

    @Test
    void largeDirectoryExportsAtExcelRowLimit() throws Exception {
        jdbc.update("""
                insert into employees(id, company_id, employee_code, first_name, last_name, email,
                                      joining_date, status, created_at, updated_at)
                select gen_random_uuid(), ?, 'BENCH-' || i, 'First', 'Last', 'bench-' || i || ?,
                       date '2025-01-01', 'ACTIVE', now(), now()
                from generate_series(1, 4997) i
                """, company.getId(), "-" + company.getId() + "@example.test");
        for (String format : new String[]{"csv", "xlsx"}) {
            long start = System.nanoTime();
            MockHttpServletResponse response = mvc.perform(get("/api/v1/reporting/exports/employee-directory")
                            .header(HttpHeaders.AUTHORIZATION, bearer(admin)).param("format", format))
                    .andExpect(status().isOk()).andReturn().getResponse();
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertEquals(5_000L, jdbc.queryForObject("""
                    select row_count from report_export_audit_events where request_id = ? and event_type = 'GENERATED'
                    """, Long.class, UUID.fromString(response.getHeader("X-Export-Request-Id"))));
            System.out.printf("Synthetic directory: rows=5000 format=%s bytes=%d elapsedMs=%d%n",
                    format, response.getContentAsByteArray().length, elapsedMillis);
        }
    }

    @Test
    void exportRejectsUnauthorizedDepartmentAndExpiredRange() throws Exception {
        UUID department = UUID.randomUUID();
        jdbc.update("""
                insert into departments(id, company_id, department_name, status, created_at, updated_at)
                values (?, ?, ?, 'ACTIVE', now(), now())
                """, department, company.getId(), "Hidden-" + department);
        jdbc.update("update employees set department_id = ? where id = ?", department, other.getId());
        String token = bearer(managerAccount);
        mvc.perform(get("/api/v1/reporting/exports/attendance-records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("format", "csv").param("from", "2026-01-01").param("to", "2026-01-31")
                        .param("departmentId", department.toString())).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/reporting/exports/attendance-records").header(HttpHeaders.AUTHORIZATION, token)
                        .param("format", "csv").param("from", "2025-01-01").param("to", "2026-12-31"))
                .andExpect(status().isBadRequest());
    }
}
