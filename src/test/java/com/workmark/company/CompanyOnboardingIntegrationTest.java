package com.workmark.company;

import com.workmark.testing.CloseTestContextAfterClass;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.workmark.auth.bootstrap.SuperAdminBootstrapService;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.auth.dto.LoginRequest;
import com.workmark.attendance.entity.Attendance;
import com.workmark.attendance.repository.AttendanceRepository;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.company.entity.Company;
import com.workmark.company.entity.CompanyStatus;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.entity.EmployeeStatus;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.entity.LeaveRequest;
import com.workmark.leave.entity.LeaveStatus;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveRequestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.time.Instant;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.jwt.secret=integration-test-jwt-secret-with-more-than-32-characters",
        "app.bootstrap.super-admin.enabled=true",
        "app.bootstrap.super-admin.name=Integration Super Admin",
        "app.bootstrap.super-admin.email=integration-super@example.com",
        "app.bootstrap.super-admin.password=IntegrationSuperPassword123",
        "app.auth.outbox.encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "app.api-docs.public=false",
        "springdoc.api-docs.enabled=true"
})
@AutoConfigureMockMvc
@Testcontainers
@CloseTestContextAfterClass
@org.junit.jupiter.api.TestMethodOrder(org.junit.jupiter.api.MethodOrderer.OrderAnnotation.class)
class CompanyOnboardingIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withInitScript("postgres-test-init.sql");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired MockMvc mockMvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired UserAccountRepository users;
    @Autowired CompanyRepository companies;
    @Autowired EmployeeRepository employeeRepository;
    @Autowired LeaveRequestRepository leaveRequests;
    @Autowired AttendanceRepository attendances;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired SuperAdminBootstrapService bootstrapService;
    @Autowired JdbcTemplate jdbc;
    @Autowired com.workmark.company.service.CompanyService companyService;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.workmark.auth.service.DevelopmentAccountTokenDelivery developmentDelivery;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    com.workmark.auth.service.CustomUserDetailsService userDetailsService;

    @BeforeEach
    void ensureSuperAdminExists() {
        bootstrapService.bootstrapIfEnabled();
    }

    @Test
    void bootstrapCreatesOnlySuperAdminWithoutTenant() {
        var admins = users.findByEmailIgnoreCase("integration-super@example.com").orElseThrow();

        assertEquals(1, users.countByRole(UserRole.SUPER_ADMIN));
        assertEquals(UserRole.SUPER_ADMIN, admins.getRole());
        assertNull(admins.getCompanyId());
        assertTrue(admins.isActive());
        assertTrue(passwordEncoder.matches("IntegrationSuperPassword123", admins.getPasswordHash()));
    }

    @Test
    @org.junit.jupiter.api.Order(1)
    void concurrentBootstrapCallsRemainIdempotent() throws Exception {
        users.findByEmailIgnoreCase("integration-super@example.com").ifPresent(admin -> {
            users.delete(admin);
            users.flush();
        });
        int workerCount = 8;
        ExecutorService executor = Executors.newFixedThreadPool(workerCount);
        CountDownLatch ready = new CountDownLatch(workerCount);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> tasks = new ArrayList<>();
        try {
            for (int i = 0; i < workerCount; i++) {
                tasks.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Concurrent bootstrap test did not start");
                    }
                    bootstrapService.bootstrapIfEnabled();
                    return null;
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            for (Future<?> task : tasks) task.get(30, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }
        assertEquals(1, users.countByRole(UserRole.SUPER_ADMIN));
    }

    @Test
    void companyRegistrationIsNotPublic() throws Exception {
        String request = companyRequest();

        mockMvc.perform(post("/api/v1/companies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void enabledApiDocumentationRequiresAuthenticationWhenNotPublic() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/v3/api-docs").with(user("docs-reader").roles("HR")))
                .andExpect(status().isOk());
    }

    @Test
    void interactiveSwaggerUiAssetsAreAbsentFromRuntimeClasspath() throws Exception {
        var resources = new org.springframework.core.io.support.PathMatchingResourcePatternResolver(
                getClass().getClassLoader())
                .getResources("classpath*:/META-INF/resources/webjars/swagger-ui/**/*.js");
        assertEquals(0, resources.length);
    }

    @Test
    @WithMockUser(roles = "COMPANY_ADMIN")
    void companyAdminCannotRegisterAnotherCompany() throws Exception {
        mockMvc.perform(post("/api/v1/companies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(companyRequest()))
                .andExpect(status().isForbidden());
    }

    @Test
    void superAdminRegistersCompanyAndOneTimeAdminActivation() throws Exception {
        String companyEmail = "company-" + UUID.randomUUID() + "@example.com";
        String adminEmail = "admin-" + UUID.randomUUID() + "@example.com";
        String request = objectMapper.writeValueAsString(java.util.Map.of(
                "companyName", "Onboarded Ltd",
                "companyEmail", companyEmail,
                "adminName", "First Admin",
                "adminEmail", adminEmail));

        String superAdminToken = login("integration-super@example.com",
                "IntegrationSuperPassword123", "192.0.2.35");
        String response = mockMvc.perform(post("/api/v1/companies")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request)
                        .header("Authorization", bearer(superAdminToken)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(response).get("data");
        String token = data.get("passwordSetupToken").asText();
        var company = companies.findById(UUID.fromString(data.get("companyId").asText())).orElseThrow();
        var pendingAdmin = users.findByEmailIgnoreCase(adminEmail).orElseThrow();

        assertEquals(company.getId(), pendingAdmin.getCompanyId());
        assertEquals(UserRole.COMPANY_ADMIN, pendingAdmin.getRole());
        assertFalse(pendingAdmin.isActive());
        assertNull(pendingAdmin.getPasswordHash());
        assertNotEquals(token, pendingAdmin.getActivationTokenHash());

        String activation = objectMapper.writeValueAsString(java.util.Map.of(
                "token", token, "password", "CompanyAdminPassword123"));
        mockMvc.perform(post("/api/v1/auth/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activation))
                .andExpect(status().isOk());

        var activatedAdmin = users.findByEmailIgnoreCase(adminEmail).orElseThrow();
        assertTrue(activatedAdmin.isActive());
        assertEquals(UserRole.COMPANY_ADMIN, activatedAdmin.getRole());
        assertTrue(passwordEncoder.matches("CompanyAdminPassword123", activatedAdmin.getPasswordHash()));
        assertNull(activatedAdmin.getActivationTokenHash());

        mockMvc.perform(post("/api/v1/auth/activate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(activation))
                .andExpect(status().isBadRequest());
    }

    @Test
    void managerAndEmployeeAccessIsScopedWhileHrRetainsCompanyWideAccess() throws Exception {
        String suffix = UUID.randomUUID().toString();
        Company company = company(suffix);
        Employee managerEmployee = employee(company.getId(), "M-" + suffix, null);
        managerEmployee = employeeRepository.save(managerEmployee);
        Employee report = employee(company.getId(), "R-" + suffix, managerEmployee.getId());
        report = employeeRepository.save(report);
        Employee outsider = employee(company.getId(), "O-" + suffix, null);
        outsider = employeeRepository.save(outsider);
        Company otherCompany = company("other-" + suffix);
        Employee otherCompanyEmployee = employeeRepository.save(
                employee(otherCompany.getId(), "X-" + suffix, null));
        UserAccount managerAccount = account(company.getId(), managerEmployee.getId(), UserRole.MANAGER,
                "manager-" + suffix + "@example.com", "ManagerPassword123");
        UserAccount employeeAccount = account(company.getId(), report.getId(), UserRole.EMPLOYEE,
                "employee-" + suffix + "@example.com", "EmployeePassword123");
        UserAccount hrAccount = account(company.getId(), null, UserRole.HR,
                "hr-" + suffix + "@example.com", "HrPassword123");
        UserAccount adminAccount = account(company.getId(), null, UserRole.COMPANY_ADMIN,
                "admin-" + suffix + "@example.com", "AdminPassword123");

        LocalDate attendanceDate = LocalDate.now().minusDays(1);
        attendances.save(new Attendance(company.getId(), report.getId(), attendanceDate,
                attendanceDate.atStartOfDay(java.time.ZoneOffset.UTC).toInstant()));
        attendances.save(new Attendance(company.getId(), outsider.getId(), attendanceDate,
                attendanceDate.atStartOfDay(java.time.ZoneOffset.UTC).toInstant()));
        LeaveRequest reportLeave = leaveRequests.save(new LeaveRequest(company.getId(), report.getId(),
                LeaveType.CASUAL, attendanceDate, attendanceDate, BigDecimal.ONE, "report request"));
        LeaveRequest outsiderLeave = leaveRequests.save(new LeaveRequest(company.getId(), outsider.getId(),
                LeaveType.CASUAL, attendanceDate, attendanceDate, BigDecimal.ONE, "unrelated request"));

        String managerToken = login(managerAccount.getEmail(), "ManagerPassword123", "192.0.2.31");
        String employeeToken = login(employeeAccount.getEmail(), "EmployeePassword123", "192.0.2.32");
        String hrToken = login(hrAccount.getEmail(), "HrPassword123", "192.0.2.33");
        String adminToken = login(adminAccount.getEmail(), "AdminPassword123", "192.0.2.34");

        mockMvc.perform(get("/api/v1/employees/{id}", report.getId()).header("Authorization", bearer(managerToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/employees/{id}", outsider.getId()).header("Authorization", bearer(managerToken)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/employees").param("search", "O-")
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                        "$.data.content", org.hamcrest.Matchers.empty()));

        mockMvc.perform(get("/api/v1/leaves/employee/{id}", report.getId())
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/leaves/employee/{id}", outsider.getId())
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/leaves/{id}/approve", outsiderLeave.getId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of("comment", "Unauthorized")))
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/leaves")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "employeeId", outsider.getId(),
                                "leaveType", LeaveType.CASUAL.name(),
                                "startDate", attendanceDate.plusDays(2).toString(),
                                "endDate", attendanceDate.plusDays(2).toString(),
                                "reason", "unauthorized")))
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isNotFound());
        assertEquals(LeaveStatus.PENDING,
                leaveRequests.findByIdAndCompanyId(outsiderLeave.getId(), company.getId()).orElseThrow().getStatus());
        assertEquals(LeaveStatus.PENDING,
                leaveRequests.findByIdAndCompanyId(reportLeave.getId(), company.getId()).orElseThrow().getStatus());

        mockMvc.perform(get("/api/v1/attendance/daily")
                        .param("date", attendanceDate.toString())
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath(
                        "$.data.content.length()", org.hamcrest.Matchers.is(1)));
        mockMvc.perform(get("/api/v1/attendance/employee")
                        .param("employeeId", outsider.getId().toString())
                        .param("from", attendanceDate.toString())
                        .param("to", attendanceDate.toString())
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/attendance/summary/monthly")
                        .param("employeeId", outsider.getId().toString())
                        .param("year", Integer.toString(attendanceDate.getYear()))
                        .param("month", Integer.toString(attendanceDate.getMonthValue()))
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/attendance/check-in")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "employeeId", outsider.getId())))
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/attendance/check-out")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "employeeId", outsider.getId())))
                        .header("Authorization", bearer(managerToken)))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/employees/me")
                        .header("Authorization", bearer(employeeToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/employees/{id}", outsider.getId())
                        .header("Authorization", bearer(employeeToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/leaves/employee/{id}", outsider.getId())
                        .header("Authorization", bearer(employeeToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/attendance/employee")
                        .param("employeeId", outsider.getId().toString())
                        .param("from", attendanceDate.toString())
                        .param("to", attendanceDate.toString())
                        .header("Authorization", bearer(employeeToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/leaves/mine").header("Authorization", bearer(employeeToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/attendance/mine")
                        .param("from", attendanceDate.toString())
                        .param("to", attendanceDate.toString())
                        .header("Authorization", bearer(employeeToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/employees/{id}", outsider.getId())
                        .header("Authorization", bearer(hrToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/leaves/employee/{id}", outsider.getId())
                        .header("Authorization", bearer(hrToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/attendance/employee")
                        .param("employeeId", outsider.getId().toString())
                        .param("from", attendanceDate.toString())
                        .param("to", attendanceDate.toString())
                        .header("Authorization", bearer(hrToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/employees/{id}", outsider.getId())
                        .header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/leaves/employee/{id}", outsider.getId())
                        .header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/attendance/employee")
                        .param("employeeId", outsider.getId().toString())
                        .param("from", attendanceDate.toString())
                        .param("to", attendanceDate.toString())
                        .header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/employees/{id}", otherCompanyEmployee.getId())
                        .header("Authorization", bearer(hrToken)))
                .andExpect(status().isNotFound());
    }

    @Test
    void deactivatingEmployeeRevokesJwtAndReactivationDoesNotRestoreAccount() throws Exception {
        String suffix = UUID.randomUUID().toString();
        Company company = company(suffix);
        Employee employee = employeeRepository.save(employee(company.getId(), "E-" + suffix, null));
        UserAccount employeeAccount = account(company.getId(), employee.getId(), UserRole.EMPLOYEE,
                "employee-deactivate-" + suffix + "@example.com", "EmployeePassword123");
        UserAccount hrAccount = account(company.getId(), null, UserRole.HR,
                "hr-deactivate-" + suffix + "@example.com", "HrPassword123");
        String employeeToken = login(employeeAccount.getEmail(), "EmployeePassword123", "192.0.2.41");
        String hrToken = login(hrAccount.getEmail(), "HrPassword123", "192.0.2.42");

        mockMvc.perform(patch("/api/v1/employees/{id}/status", employee.getId())
                        .param("status", EmployeeStatus.INACTIVE.name())
                        .header("Authorization", bearer(hrToken)))
                .andExpect(status().isOk());
        UserAccount deactivated = users.findById(employeeAccount.getId()).orElseThrow();
        assertFalse(deactivated.isActive());
        assertEquals(employeeAccount.getTokenVersion() + 1, deactivated.getTokenVersion());
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", bearer(employeeToken)))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/auth/login").with(remoteAddress("192.0.2.41"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(
                                employeeAccount.getEmail(), "EmployeePassword123"))))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(patch("/api/v1/employees/{id}/status", employee.getId())
                        .param("status", EmployeeStatus.ACTIVE.name())
                        .header("Authorization", bearer(hrToken)))
                .andExpect(status().isOk());
        assertFalse(users.findById(employeeAccount.getId()).orElseThrow().isActive());
    }

    @Test
    void onlySuperAdminCanChangeCompanyStatusAndTransitionsAreAudited() throws Exception {
        String suffix = UUID.randomUUID().toString();
        Company company = company("lifecycle-" + suffix);
        for (UserRole role : List.of(UserRole.COMPANY_ADMIN, UserRole.HR, UserRole.MANAGER, UserRole.EMPLOYEE)) {
            UUID employeeId = null;
            if (role == UserRole.MANAGER || role == UserRole.EMPLOYEE) {
                Employee linkedEmployee = employeeRepository.save(
                        employee(company.getId(), role.name() + "-" + suffix, null));
                employeeId = linkedEmployee.getId();
            }

            UserAccount account = account(company.getId(), employeeId, role,
                    role.name().toLowerCase() + "-" + suffix + "@example.com", "RolePassword123");
            String token = login(account.getEmail(), "RolePassword123", "192.0.2.90");
            mockMvc.perform(patch("/api/v1/companies/{id}/status", company.getId())
                            .param("status", CompanyStatus.INACTIVE.name())
                            .param("reason", "Policy review")
                            .header("Authorization", bearer(token)))
                    .andExpect(status().isForbidden());
        }

        String superAdminToken = login("integration-super@example.com",
                "IntegrationSuperPassword123", "192.0.2.91");
        mockMvc.perform(patch("/api/v1/companies/{id}/status", company.getId())
                        .param("status", CompanyStatus.INACTIVE.name())
                        .param("reason", "Policy review")
                        .header("Authorization", bearer(superAdminToken)))
                .andExpect(status().isOk());
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_status_history WHERE company_id = ?", Integer.class, company.getId()));

        mockMvc.perform(patch("/api/v1/companies/{id}/status", company.getId())
                        .param("status", CompanyStatus.ACTIVE.name())
                        .param("reason", "Policy resolved")
                        .header("Authorization", bearer(superAdminToken)))
                .andExpect(status().isOk());
        assertEquals(2, jdbc.queryForObject(
                "SELECT COUNT(*) FROM company_status_history WHERE company_id = ?", Integer.class, company.getId()));
        assertEquals("ACTIVE", companies.findById(company.getId()).orElseThrow().getStatus().name());
        assertThrows(org.springframework.dao.DataAccessException.class,
                () -> jdbc.update("""
                        UPDATE company_status_history
                        SET new_status = 'INACTIVE'
                        WHERE company_id = ?
                        """, company.getId()));
    }

    @Test
    void directoryPagingEmailSearchAndStatusFiltering() throws Exception {
        String suffix = UUID.randomUUID().toString();
        Company first = company("page-" + suffix + "-a");
        company("page-" + suffix + "-b");
        company("page-" + suffix + "-c");
        UserAccount admin = account(first.getId(), null, UserRole.COMPANY_ADMIN,
                "find-" + suffix + "@example.com", "CompanyAdminPassword123");
        String superToken = login("integration-super@example.com", "IntegrationSuperPassword123", "192.0.2.131");
        JsonNode[] pages = new JsonNode[2];
        for (int page = 0; page < 2; page++) {
            String result = mockMvc.perform(get("/api/v1/companies").param("search", "page-" + suffix)
                            .param("page", Integer.toString(page)).param("size", "1")
                            .param("sort", "companyName,asc").header("Authorization", bearer(superToken)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            pages[page] = objectMapper.readTree(result).get("data");
            assertEquals(3, pages[page].get("totalElements").asInt());
        }
        assertNotEquals(pages[0].get("content").get(0).get("id").asText(),
                pages[1].get("content").get(0).get("id").asText());
        mockMvc.perform(get("/api/v1/companies").param("search", admin.getEmail())
                        .param("size", "500").header("Authorization", bearer(superToken)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.data.pageSize").value(100))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.data.totalElements").value(1));
        mockMvc.perform(post("/api/v1/companies/{id}/suspend", first.getId())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"test\"}")
                        .header("Authorization", bearer(superToken))).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/companies").param("search", "page-" + suffix)
                        .param("status", "SUSPENDED").header("Authorization", bearer(superToken)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.data.totalElements").value(1));
    }

    @Test
    void directoryDetailsSummaryAndTenantAuthorization() throws Exception {
        String suffix = UUID.randomUUID().toString();
        Company company = company(suffix);
        UserAccount admin = account(company.getId(), null, UserRole.COMPANY_ADMIN,
                "directory-" + suffix + "@example.com", "CompanyAdminPassword123");
        String superToken = login("integration-super@example.com", "IntegrationSuperPassword123", "192.0.2.120");
        String result = mockMvc.perform(get("/api/v1/companies")
                        .param("search", suffix).param("size", "1")
                        .param("sort", "companyName,asc").header("Authorization", bearer(superToken)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(result).get("data");
        assertEquals(1, data.get("totalElements").asInt());
        assertEquals(company.getId().toString(), data.get("content").get(0).get("id").asText());
        assertEquals(admin.getEmail(), data.get("content").get(0).get("companyAdmin").get("email").asText());
        assertEquals("ACTIVE", data.get("content").get(0).get("companyAdmin").get("activationStatus").asText());
        mockMvc.perform(get("/api/v1/companies/{id}", company.getId())
                        .header("Authorization", bearer(superToken))).andExpect(status().isOk());
        String summary = mockMvc.perform(get("/api/v1/companies/summary").header("Authorization", bearer(superToken)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode counts = objectMapper.readTree(summary).get("data");
        assertEquals(jdbc.queryForObject("SELECT count(*) FROM companies", Long.class),
                counts.get("totalCompanies").asLong());
        assertEquals(jdbc.queryForObject("SELECT count(*) FROM companies WHERE status='ACTIVE'", Long.class),
                counts.get("activeCompanies").asLong());
        assertEquals(jdbc.queryForObject("SELECT count(*) FROM companies WHERE status='INACTIVE'", Long.class),
                counts.get("suspendedCompanies").asLong());
        assertEquals(jdbc.queryForObject("SELECT count(*) FROM companies WHERE status='ARCHIVED'", Long.class),
                counts.get("archivedCompanies").asLong());
        mockMvc.perform(get("/api/v1/companies").param("sort", "email,asc")
                        .header("Authorization", bearer(superToken))).andExpect(status().isBadRequest());
        String adminToken = login(admin.getEmail(), "CompanyAdminPassword123", "192.0.2.121");
        mockMvc.perform(get("/api/v1/companies").header("Authorization", bearer(adminToken)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/companies/{id}", company.getId()).header("Authorization", bearer(adminToken)))
                .andExpect(status().isForbidden());
    }

    @Test
    void suspensionArchiveAndRestoreNeverReviveOldTokens() throws Exception {
        String suffix = UUID.randomUUID().toString();
        Company company = company("policy-" + suffix);
        UserAccount admin = account(company.getId(), null, UserRole.COMPANY_ADMIN,
                "policy-" + suffix + "@example.com", "CompanyAdminPassword123");
        UserAccount disabled = account(company.getId(), null, UserRole.HR,
                "disabled-" + suffix + "@example.com", "CompanyAdminPassword123");
        disabled.deactivate();
        users.save(disabled);
        Company other = company("unaffected-" + suffix);
        UserAccount otherAdmin = account(other.getId(), null, UserRole.COMPANY_ADMIN,
                "other-" + suffix + "@example.com", "CompanyAdminPassword123");
        String otherToken = login(otherAdmin.getEmail(), "CompanyAdminPassword123", "192.0.2.128");
        String superToken = login("integration-super@example.com", "IntegrationSuperPassword123", "192.0.2.122");
        String oldToken = login(admin.getEmail(), "CompanyAdminPassword123", "192.0.2.123");
        String reason = "{\"reason\":\"Approved operational review\"}";
        for (String action : List.of("suspend", "reactivate", "archive", "restore", "reactivate")) {
            mockMvc.perform(post("/api/v1/companies/{id}/" + action, company.getId())
                            .contentType(MediaType.APPLICATION_JSON).content(reason)
                            .header("Authorization", bearer(superToken)))
                    .andExpect(status().isOk());
            assertUnauthorized("/api/v1/companies/me", oldToken);
            mockMvc.perform(get("/api/v1/companies/me").header("Authorization", bearer(otherToken)))
                    .andExpect(status().isOk());
            if (action.equals("suspend") || action.equals("archive") || action.equals("restore")) {
                mockMvc.perform(post("/api/v1/auth/login").with(remoteAddress("192.0.2.129"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(new LoginRequest(
                                        admin.getEmail(), "CompanyAdminPassword123"))))
                        .andExpect(status().isForbidden());
            }
            if (action.equals("archive")) {
                mockMvc.perform(post("/api/v1/auth/password-reset/request").with(remoteAddress("192.0.2.130"))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(java.util.Map.of("email", admin.getEmail()))))
                        .andExpect(status().isAccepted())
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                                .jsonPath("$.data.developmentToken").doesNotExist());
                mockMvc.perform(get("/api/v1/companies").param("search", company.getId().toString())
                                .header("Authorization", bearer(superToken)))
                        .andExpect(status().isOk())
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                                .jsonPath("$.data.totalElements").value(0));
                mockMvc.perform(get("/api/v1/companies").param("search", company.getId().toString()).param("status", "ARCHIVED")
                                .header("Authorization", bearer(superToken)))
                        .andExpect(status().isOk())
                        .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                                .jsonPath("$.data.totalElements").value(1));
            }
            if (action.equals("restore")) {
                assertEquals(CompanyStatus.INACTIVE, companies.findById(company.getId()).orElseThrow().getStatus());
            }
        }
        String freshToken = login(admin.getEmail(), "CompanyAdminPassword123", "192.0.2.124");
        mockMvc.perform(get("/api/v1/companies/me").header("Authorization", bearer(freshToken)))
                .andExpect(status().isOk());
        assertFalse(users.findById(disabled.getId()).orElseThrow().isActive());
        mockMvc.perform(get("/api/v1/companies/{id}/history", company.getId())
                        .header("Authorization", bearer(superToken)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.data.length()").value(5));
    }

    @Test
    void resendSupersedesSetupTokenAndUsesDurableOutbox() throws Exception {
        String superToken = login("integration-super@example.com", "IntegrationSuperPassword123", "192.0.2.125");
        String response = mockMvc.perform(post("/api/v1/companies").contentType(MediaType.APPLICATION_JSON)
                        .content(companyRequest()).header("Authorization", bearer(superToken)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        JsonNode data = objectMapper.readTree(response).get("data");
        UUID companyId = UUID.fromString(data.get("companyId").asText());
        String oldToken = data.get("passwordSetupToken").asText();
        org.mockito.Mockito.doReturn(false).when(developmentDelivery).exposesDevelopmentToken();
        String resend = mockMvc.perform(post("/api/v1/companies/{id}/admin/activation/resend", companyId)
                        .header("Authorization", bearer(superToken)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(resend.contains(oldToken));
        assertEquals(1, jdbc.queryForObject(
                "SELECT count(*) FROM company_activation_resend_history WHERE company_id=?", Integer.class, companyId));
        mockMvc.perform(post("/api/v1/companies/{id}/admin/activation/resend", companyId)
                        .header("Authorization", bearer(superToken)))
                .andExpect(status().isTooManyRequests());
        mockMvc.perform(post("/api/v1/auth/activate").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(java.util.Map.of(
                                "token", oldToken, "password", "CompanyAdminPassword123"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/companies/{id}", companyId).header("Authorization", bearer(superToken)))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.data.companyAdmin.activationStatus").value("PENDING"));
    }

    @Test
    void everyTenantRoleIsDeniedPlatformManagement() throws Exception {
        UUID id = UUID.randomUUID();
        for (String role : List.of("COMPANY_ADMIN", "HR", "MANAGER", "EMPLOYEE")) {
            for (String path : List.of("/api/v1/companies", "/api/v1/companies/summary",
                    "/api/v1/companies/" + id, "/api/v1/companies/" + id + "/history")) {
                mockMvc.perform(get(path).with(user("tenant-user").roles(role))).andExpect(status().isForbidden());
            }
            for (String action : List.of("suspend", "reactivate", "archive", "restore")) {
                mockMvc.perform(post("/api/v1/companies/{id}/" + action, id)
                                .with(user("tenant-user").roles(role))
                                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"test\"}"))
                        .andExpect(status().isForbidden());
            }
            mockMvc.perform(post("/api/v1/companies/{id}/admin/activation/resend", id)
                            .with(user("tenant-user").roles(role))).andExpect(status().isForbidden());
        }
    }

    @Test
    void lifecycleRollbackPreservesStatusAndTokenVersionWhenAuditInsertFails() {
        Company company = company("rollback-" + UUID.randomUUID());
        UserAccount admin = account(company.getId(), null, UserRole.COMPANY_ADMIN,
                "rollback-" + UUID.randomUUID() + "@example.com", "CompanyAdminPassword123");
        var fakeActor = new com.workmark.security.CurrentUser(UUID.randomUUID(), null, null,
                "missing@example.com", "unused", UserRole.SUPER_ADMIN, 0);
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> companyService.setStatus(company.getId(), CompanyStatus.INACTIVE, "reason", fakeActor));
        assertEquals(CompanyStatus.ACTIVE, companies.findById(company.getId()).orElseThrow().getStatus());
        assertEquals(0, users.findById(admin.getId()).orElseThrow().getTokenVersion());
    }

    @Test
    void staleConcurrentAccountUpdateCannotRestoreOldTokenVersion() throws Exception {
        Company company = company("race-" + UUID.randomUUID());
        UserAccount admin = account(company.getId(), null, UserRole.COMPANY_ADMIN,
                "race-" + UUID.randomUUID() + "@example.com", "CompanyAdminPassword123");
        String oldToken = login(admin.getEmail(), "CompanyAdminPassword123", "192.0.2.126");
        String superToken = login("integration-super@example.com", "IntegrationSuperPassword123", "192.0.2.127");
        CountDownLatch loaded = new CountDownLatch(1);
        CountDownLatch changed = new CountDownLatch(1);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> staleUpdate = executor.submit(() -> assertThrows(RuntimeException.class, () ->
                    new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                            .executeWithoutResult(status -> {
                                UserAccount stale = users.findById(admin.getId()).orElseThrow();
                                loaded.countDown();
                                try {
                                    if (!changed.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out");
                                } catch (InterruptedException exception) {
                                    Thread.currentThread().interrupt();
                                    throw new IllegalStateException(exception);
                                }

                                stale.invalidateTokens();
                                users.flush();
                            })));
            assertTrue(loaded.await(10, TimeUnit.SECONDS));
            for (String action : List.of("suspend", "reactivate")) {
                mockMvc.perform(post("/api/v1/companies/{id}/" + action, company.getId())
                                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"race test\"}")
                                .header("Authorization", bearer(superToken)))
                        .andExpect(status().isOk());
            }
            changed.countDown();
            staleUpdate.get(10, TimeUnit.SECONDS);
            assertUnauthorized("/api/v1/companies/me", oldToken);
            assertTrue(users.findById(admin.getId()).orElseThrow().getTokenVersion() > 0);
        } finally {
            changed.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void loginStartedBeforeSuspensionCannotCreateAValidTokenAfterReactivation() throws Exception {
        Company company = company("login-race-" + UUID.randomUUID());
        String email = "login-race-" + UUID.randomUUID() + "@example.com";
        account(company.getId(), null, UserRole.COMPANY_ADMIN, email, "CompanyAdminPassword123");
        String superToken = login("integration-super@example.com", "IntegrationSuperPassword123", "192.0.2.132");
        CountDownLatch principalLoaded = new CountDownLatch(1);
        CountDownLatch resumeLogin = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(invocation -> {
            Object principal = invocation.callRealMethod();
            if (email.equals(invocation.getArgument(0))) {
                principalLoaded.countDown();
                if (!resumeLogin.await(20, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Timed out waiting to resume login");
                }
            }
            return principal;
        }).when(userDetailsService).loadUserByUsername(org.mockito.ArgumentMatchers.anyString());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<String> inFlightLogin = executor.submit(
                    () -> login(email, "CompanyAdminPassword123", "192.0.2.133"));
            assertTrue(principalLoaded.await(20, TimeUnit.SECONDS));
            for (String action : List.of("suspend", "reactivate")) {
                mockMvc.perform(post("/api/v1/companies/{id}/" + action, company.getId())
                                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"test\"}")
                                .header("Authorization", bearer(superToken)))
                        .andExpect(status().isOk());
            }
            resumeLogin.countDown();
            assertUnauthorized("/api/v1/auth/me", inFlightLogin.get(20, TimeUnit.SECONDS));
            String freshToken = login(email, "CompanyAdminPassword123", "192.0.2.134");
            mockMvc.perform(get("/api/v1/auth/me").header("Authorization", bearer(freshToken)))
                    .andExpect(status().isOk());
        } finally {
            resumeLogin.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void concurrentSuspensionsSerializeAndAuditOnlyOneTransition() throws Exception {
        Company company = company("concurrent-" + UUID.randomUUID());
        UserAccount admin = account(company.getId(), null, UserRole.COMPANY_ADMIN,
                "concurrent-" + UUID.randomUUID() + "@example.com", "CompanyAdminPassword123");
        UserAccount platform = users.findByEmailIgnoreCase("integration-super@example.com").orElseThrow();
        var actor = new com.workmark.security.CurrentUser(platform.getId(), null, null, platform.getEmail(),
                "unused", UserRole.SUPER_ADMIN, platform.getTokenVersion());
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Integer> suspend = () -> {
                if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out");
                try {
                    companyService.transition(company.getId(), CompanyStatus.INACTIVE, "reason", actor,
                            CompanyStatus.ACTIVE);
                    return 200;
                } catch (com.workmark.common.exception.ApiException exception) {
                    return exception.getStatus().value();
                }
            };
            Future<Integer> one = workers.submit(suspend);
            Future<Integer> two = workers.submit(suspend);
            start.countDown();
            assertEquals(java.util.Set.of(200, 409), java.util.Set.of(one.get(15, TimeUnit.SECONDS),
                    two.get(15, TimeUnit.SECONDS)));
            assertEquals(1, jdbc.queryForObject(
                    "SELECT count(*) FROM company_status_history WHERE company_id=?", Integer.class, company.getId()));
            assertEquals(1, users.findById(admin.getId()).orElseThrow().getTokenVersion());
        } finally {
            start.countDown();
            workers.shutdownNow();
        }
    }

    @Test
    void jwtRejectionsAreEnforcedAtTheHttpBoundary() throws Exception {
        Company company = company("jwt-" + UUID.randomUUID());
        UserAccount account = account(company.getId(), null, UserRole.HR,
                "jwt-" + UUID.randomUUID() + "@example.com", "JwtPassword123");
        String path = "/api/v1/auth/me";
        int tokenVersion = account.getTokenVersion();

        mockMvc.perform(get(path).header("Authorization", bearer(jwt(account, tokenVersion,
                        Instant.now().plusSeconds(120), "workmark", "workmark-api", true, null))))
                .andExpect(status().isOk());
        assertUnauthorized(path, jwt(account, tokenVersion, Instant.now().plusSeconds(120),
                "workmark", "workmark-api", false, null));
        assertUnauthorized(path, jwt(account, tokenVersion + 1, Instant.now().plusSeconds(120),
                "workmark", "workmark-api", true, null));
        assertUnauthorized(path, jwt(account, tokenVersion, Instant.now().minusSeconds(1),
                "workmark", "workmark-api", true, null));
        assertUnauthorized(path, jwt(account, tokenVersion, Instant.now().plusSeconds(120),
                "wrong-issuer", "workmark-api", true, null));
        assertUnauthorized(path, jwt(account, tokenVersion, Instant.now().plusSeconds(120),
                "workmark", "wrong-audience", true, null));
        assertUnauthorized(path, jwt(account, tokenVersion, Instant.now().plusSeconds(120),
                "workmark", "workmark-api", true, "wrong-signature-secret-with-at-least-32-bytes"));

        company.setStatus(CompanyStatus.INACTIVE);
        companies.save(company);
        assertUnauthorized(path, jwt(account, tokenVersion, Instant.now().plusSeconds(120),
                "workmark", "workmark-api", true, null));
    }

    @Test
    void securityResponseHeadersArePresentOnHttpResponses() throws Exception {
        mockMvc.perform(get("/actuator/health").secure(true))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Content-Security-Policy", org.hamcrest.Matchers.containsString("frame-ancestors 'none'")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Permissions-Policy", org.hamcrest.Matchers.containsString("camera=()")))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("X-Content-Type-Options", "nosniff"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("X-Frame-Options", "DENY"));

        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());
        String superAdminToken = login("integration-super@example.com",
                "IntegrationSuperPassword123", "192.0.2.92");
        mockMvc.perform(get("/actuator/metrics").header("Authorization", bearer(superAdminToken)))
                .andExpect(status().isOk());
    }

    private UserAccount account(UUID companyId, UUID employeeId, UserRole role, String email, String password) {
        UserAccount account = new UserAccount(companyId, email, passwordEncoder.encode(password), role);
        account.setEmployeeId(employeeId);
        return users.save(account);
    }

    private Company company(String suffix) {
        return companies.save(new Company("Test Co " + suffix, "company-" + suffix + "@example.com", null, null));
    }

    private Employee employee(UUID companyId, String code, UUID managerId) {
        return new Employee(companyId, code, "First", "Last", code.toLowerCase() + "@example.com",
                null, null, managerId, null, LocalDate.now().minusYears(1));
    }

    private String login(String email, String password, String remoteAddress) throws Exception {
        String response = mockMvc.perform(post("/api/v1/auth/login").with(remoteAddress(remoteAddress))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, password))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("data").get("accessToken").asText();
    }

    private RequestPostProcessor remoteAddress(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }

    private void assertUnauthorized(String path, String token) throws Exception {
        String response = mockMvc.perform(get(path).header("Authorization", bearer(token)))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();
        assertFalse(response.contains(token));
        assertFalse(response.contains("integration-test-jwt-secret"));
    }

    private String jwt(UserAccount account, int version, Instant expiresAt, String issuer, String audience,
                       boolean includeVersion, String signingSecret) {
        String secret = signingSecret == null
                ? "integration-test-jwt-secret-with-more-than-32-characters" : signingSecret;
        var builder = Jwts.builder().subject(account.getId().toString())
                .issuedAt(Date.from(Instant.now().minusSeconds(5)))
                .expiration(Date.from(expiresAt));
        if (issuer != null) builder.issuer(issuer);
        if (audience != null) builder.audience().add(audience).and();
        if (includeVersion) builder.claim("ver", version);
        return builder.signWith(Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8))).compact();
    }

    private String companyRequest() throws Exception {
        return objectMapper.writeValueAsString(java.util.Map.of(
                "companyName", "Private Registration",
                "companyEmail", "private-" + UUID.randomUUID() + "@example.com",
                "adminName", "Company Admin",
                "adminEmail", "admin-" + UUID.randomUUID() + "@example.com"));
    }
}
