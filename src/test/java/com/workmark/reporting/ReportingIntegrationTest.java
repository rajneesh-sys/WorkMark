package com.workmark.reporting;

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
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.jwt.secret=reporting-integration-test-secret-more-than-32-characters")
@AutoConfigureMockMvc
@Testcontainers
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
}
