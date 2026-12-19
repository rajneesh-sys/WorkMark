package com.workmark.employee.importing;

import com.workmark.testing.PostgresTestDatabase;
import com.workmark.testing.CloseTestContextAfterClass;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.workmark.auth.dto.CreateEmployeeAccountRequest;
import com.workmark.auth.service.AccountTokenDelivery;
import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.auth.service.AuthService;
import com.workmark.common.exception.ApiException;
import com.workmark.company.entity.Company;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.department.entity.Department;
import com.workmark.department.repository.DepartmentRepository;
import com.workmark.employee.dto.EmployeeImportDtos.ConfirmRequest;
import com.workmark.employee.dto.EmployeeImportDtos.ImportMode;
import com.workmark.employee.dto.EmployeeImportDtos.ImportStatus;
import com.workmark.employee.dto.EmployeeImportDtos.ImportView;
import com.workmark.employee.dto.EmployeeRequest;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.leave.entity.LeaveAccrualEligibilitySource;
import com.workmark.leave.entity.LeaveAccrualEligibilityStatus;
import com.workmark.leave.entity.LeaveType;
import com.workmark.leave.repository.LeaveAccrualEligibilityRepository;
import com.workmark.security.CurrentUser;
import com.workmark.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.jwt.secret=employee-import-integration-secret-more-than-32-characters",
        "app.auth.outbox.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "app.employee-import.max-file-bytes=12288",
        "app.employee-import.max-rows=50",
        "spring.servlet.multipart.max-file-size=8KB",
        "spring.servlet.multipart.max-request-size=16KB"
})
@AutoConfigureMockMvc
@CloseTestContextAfterClass
class EmployeeImportIntegrationTest {
    private static final String HEADER = "Employee Code,First Name,Last Name,Email,Phone,Department,Designation,"
            + "Manager Employee Code,Joining Date\n";

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        PostgresTestDatabase.registerProperties(registry, EmployeeImportIntegrationTest.class);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired CompanyRepository companies;
    @Autowired DepartmentRepository departments;
    @Autowired EmployeeRepository employees;
    @Autowired LeaveAccrualEligibilityRepository accrualEligibility;
    @Autowired UserAccountRepository users;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;
    @Autowired EmployeeImportService service;
    @MockitoSpyBean AuthService auth;
    @MockitoSpyBean EmployeeImportRepository importRepository;
    @MockitoSpyBean AccountTokenDelivery tokenDelivery;

    Company company;
    Company foreignCompany;
    Department engineering;
    Department foreignDepartment;
    Employee existingManager;
    Employee foreignManager;
    UserAccount admin;
    UserAccount hr;
    UserAccount manager;
    UserAccount employee;
    UserAccount foreignAdmin;
    String suffix;

    @BeforeEach
    void setUp() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        company = companies.saveAndFlush(new Company("Company " + suffix, suffix + "@company.test", null, null));
        foreignCompany = companies.saveAndFlush(new Company("Other " + suffix, suffix + "@other.test", null, null));
        engineering = departments.saveAndFlush(new Department(company.getId(), "Engineering", null));
        foreignDepartment = departments.saveAndFlush(new Department(foreignCompany.getId(), "Finance", null));
        existingManager = employees.saveAndFlush(new Employee(company.getId(), "BOSS-" + suffix, "Big", "Boss",
                "boss-" + suffix + "@employee.test", null, null, null, null, LocalDate.of(2024, 1, 1)));
        foreignManager = employees.saveAndFlush(new Employee(foreignCompany.getId(), "FOREIGN-" + suffix, "Far",
                "Away", "far-" + suffix + "@employee.test", null, null, null, null, LocalDate.of(2024, 1, 1)));
        admin = account(company.getId(), "admin-" + suffix, UserRole.COMPANY_ADMIN, null);
        hr = account(company.getId(), "hr-" + suffix, UserRole.HR, null);
        manager = account(company.getId(), "manager-" + suffix, UserRole.MANAGER, existingManager.getId());
        Employee self = employees.saveAndFlush(new Employee(company.getId(), "SELF-" + suffix, "Plain", "Employee",
                "self-" + suffix + "@employee.test", null, null, null, null, LocalDate.of(2024, 1, 1)));
        employee = account(company.getId(), "employee-" + suffix, UserRole.EMPLOYEE, self.getId());
        foreignAdmin = account(foreignCompany.getId(), "foreign-" + suffix, UserRole.COMPANY_ADMIN, null);
        doCallRealMethod().when(auth).createEmployeeAccount(any(), any(), any());
    }

    @Test
    void adminPreviewsConfirmsAndAuditsAnImportWithInFileManagers() throws Exception {
        String csv = HEADER
                + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,+91 1,engineering,Lead,BOSS-" + suffix + ",2025-01-15\n"
                + code("B") + ",Ravi,Rao,ravi-" + suffix + "@example.com,,,Engineer," + code("A") + ",2025-02-01\n"
                + code("C") + ",Meera,Iyer,meera-" + suffix + "@example.com,,Engineering,," + code("B") + ",2025/03/01\n";

        JsonNode preview = upload(admin, "people.csv", csv, HttpStatus.CREATED);
        assertEquals("PENDING_CONFIRMATION", preview.get("status").asText());
        assertEquals(3, preview.get("summary").get("totalRows").asInt());
        assertEquals(3, preview.get("summary").get("validRows").asInt());
        assertEquals("asha-" + suffix + "@example.com", preview.get("rows").get(0).get("values").get("email").asText());
        UUID importId = UUID.fromString(preview.get("id").asText());

        JsonNode result = confirm(admin, importId, "{}", HttpStatus.OK);
        assertEquals("COMPLETED", result.get("status").asText());
        assertEquals(3, result.get("summary").get("createdRows").asInt());
        assertEquals("ALL_OR_NOTHING", result.get("mode").asText());
        assertTrue(result.get("summary").get("accountsProvisioned").isNull());

        Employee a = employees.findAllByCompanyIdAndEmployeeCodeLowerIn(company.getId(), List.of(code("A").toLowerCase())).get(0);
        Employee b = employees.findAllByCompanyIdAndEmployeeCodeLowerIn(company.getId(), List.of(code("B").toLowerCase())).get(0);
        Employee c = employees.findAllByCompanyIdAndEmployeeCodeLowerIn(company.getId(), List.of(code("C").toLowerCase())).get(0);
        assertEquals(existingManager.getId(), a.getManagerId());
        assertEquals(engineering.getId(), a.getDepartmentId());
        assertEquals(a.getId(), b.getManagerId());
        assertEquals(b.getId(), c.getManagerId());
        assertEquals(LocalDate.of(2025, 3, 1), c.getJoiningDate());
        assertEquals("asha-" + suffix + "@example.com", a.getEmail());
        assertEquals(a.getId().toString(), result.get("rows").get(0).get("employeeId").asText());
        assertEquals(0, users.findAllByCompanyIdAndEmployeeIdAndActiveTrue(company.getId(), a.getId()).size());
        for (Employee imported : List.of(a, b, c)) {
            for (LeaveType leaveType : List.of(LeaveType.CASUAL, LeaveType.SICK, LeaveType.EARNED)) {
                var gate = accrualEligibility.findByCompanyIdAndEmployeeIdAndLeaveType(
                        company.getId(), imported.getId(), leaveType).orElseThrow();
                assertEquals(LeaveAccrualEligibilityStatus.PENDING, gate.getStatus());
                assertEquals(LeaveAccrualEligibilitySource.BULK_IMPORT, gate.getSource());
            }
        }

        // Repeating the confirmation is idempotent and does not create duplicates.
        JsonNode repeated = confirm(hr, importId, "{\"mode\":\"VALID_ROWS_ONLY\"}", HttpStatus.OK);
        assertEquals("COMPLETED", repeated.get("status").asText());
        assertEquals(3, repeated.get("summary").get("createdRows").asInt());
        assertEquals(5, jdbc.queryForObject("select count(*) from employees where company_id = ?", Integer.class,
                company.getId()));

        mvc.perform(get("/api/v1/employees/imports").header(HttpHeaders.AUTHORIZATION, bearer(hr)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].id").value(importId.toString()))
                .andExpect(jsonPath("$.data.content[0].actorEmail").value(admin.getEmail()))
                .andExpect(jsonPath("$.data.content[0].status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.content[0].rows").doesNotExist());
        assertEquals("COMPLETED", jdbc.queryForObject(
                "select status from employee_imports where id = ?", String.class, importId));
    }

    @Test
    void postCutoverIndividualHireIsVerifiedButHistoricalJoiningDateRemainsPending() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.of(company.getTimeZoneId()));
        for (LocalDate joiningDate : List.of(today, today.minusDays(1))) {
            String employeeCode = "HIRE-" + UUID.randomUUID().toString().substring(0, 8);
            EmployeeRequest request = new EmployeeRequest(employeeCode, "Hire", "Test",
                    employeeCode.toLowerCase() + "@example.com", null, null, null, null, joiningDate);

            MvcResult result = mvc.perform(post("/api/v1/employees")
                            .header(HttpHeaders.AUTHORIZATION, bearer(hr))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(request)))
                    .andExpect(status().isCreated())
                    .andReturn();
            UUID employeeId = UUID.fromString(json.readTree(result.getResponse().getContentAsString())
                    .get("data").get("id").asText());
            LeaveAccrualEligibilityStatus expected = joiningDate.equals(today)
                    ? LeaveAccrualEligibilityStatus.VERIFIED_NEW_HIRE
                    : LeaveAccrualEligibilityStatus.PENDING;

            for (LeaveType leaveType : List.of(LeaveType.CASUAL, LeaveType.SICK, LeaveType.EARNED)) {
                assertEquals(expected, accrualEligibility.findByCompanyIdAndEmployeeIdAndLeaveType(
                        company.getId(), employeeId, leaveType).orElseThrow().getStatus());
            }
        }
    }

    @Test
    void previewReportsInvalidDuplicateAndCrossTenantRowsAndAtomicConfirmRejectsThem() throws Exception {
        String csv = HEADER
                + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,Finance,,,2025-01-15\n"
                + code("B") + ",Ravi,,ravi-" + suffix + "@example.com,,,,FOREIGN-" + suffix + ",13/01/2025\n"
                + "BOSS-" + suffix + ",Dup,Code,new-" + suffix + "@example.com,,,,,2025-01-15\n"
                + code("D") + ",Dup,Email,boss-" + suffix + "@employee.test,,,,,2025-01-15\n"
                + code("E") + ",Cycle,One,e-" + suffix + "@example.com,,,," + code("F") + ",2025-01-15\n"
                + code("F") + ",Cycle,Two,f-" + suffix + "@example.com,,,," + code("E") + ",2025-01-15\n"
                + code("G") + ",Fine,Row,g-" + suffix + "@example.com,,,,,2025-01-15\n";

        JsonNode preview = upload(hr, "people.csv", csv, HttpStatus.CREATED);
        JsonNode summary = preview.get("summary");
        assertEquals(7, summary.get("totalRows").asInt());
        assertEquals(1, summary.get("validRows").asInt());
        assertEquals(4, summary.get("invalidRows").asInt());
        assertEquals(2, summary.get("duplicateRows").asInt());
        JsonNode rows = preview.get("rows");
        assertEquals("DEPARTMENT_NOT_FOUND", rows.get(0).get("errors").get(0).get("code").asText());
        List<String> rowTwo = codes(rows.get(1));
        assertTrue(rowTwo.contains("REQUIRED") && rowTwo.contains("INVALID_DATE") && rowTwo.contains("MANAGER_NOT_FOUND"),
                rowTwo.toString());
        assertEquals("DUPLICATE", rows.get(2).get("status").asText());
        assertEquals("DUPLICATE", rows.get(3).get("status").asText());
        assertEquals("MANAGER_CYCLE", rows.get(4).get("errors").get(0).get("code").asText());
        assertEquals("VALID", rows.get(6).get("status").asText());
        UUID importId = UUID.fromString(preview.get("id").asText());

        JsonNode rejected = confirm(hr, importId,
                "{\"mode\":\"ALL_OR_NOTHING\",\"provisionAccounts\":true}", HttpStatus.OK);
        assertEquals("REJECTED", rejected.get("status").asText());
        assertEquals(0, rejected.get("summary").get("createdRows").asInt());
        assertTrue(rejected.get("failureReason").asText().contains("nothing was imported"));
        assertEquals("SKIPPED", rejected.get("rows").get(6).get("status").asText());
        assertEquals(2, jdbc.queryForObject("select count(*) from employees where company_id = ?", Integer.class,
                company.getId()));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from user_accounts where company_id = ? and role = 'EMPLOYEE' and email like '%@example.com'",
                Integer.class, company.getId()));

        MvcResult report = mvc.perform(get("/api/v1/employees/imports/" + importId + "/error-report")
                        .header(HttpHeaders.AUTHORIZATION, bearer(hr)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "text/csv"))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, org.hamcrest.Matchers.containsString("attachment")))
                .andReturn();
        String csvReport = report.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(csvReport.startsWith("Row,Status,Errors,Employee Code"));
        assertTrue(csvReport.contains("\"Department \"\"Finance\"\" does not exist in this company\""));
        assertTrue(csvReport.contains("Circular reporting relationship"));

        // A rejected import can no longer be confirmed.
        mvc.perform(post("/api/v1/employees/imports/" + importId + "/confirm")
                        .header(HttpHeaders.AUTHORIZATION, bearer(hr)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict());
    }

    @Test
    void validRowsOnlyModeImportsOnlyRowsThatAreStillValid() throws Exception {
        String csv = HEADER
                + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,,,,2025-01-15\n"
                + code("B") + ",Bad,Row,not-an-email,,,,,2025-01-15\n"
                + code("C") + ",Blocked,Child,c-" + suffix + "@example.com,,,," + code("B") + ",2025-01-15\n";
        UUID importId = UUID.fromString(upload(admin, "people.csv", csv, HttpStatus.CREATED).get("id").asText());

        JsonNode result = confirm(admin, importId, "{\"mode\":\"VALID_ROWS_ONLY\"}", HttpStatus.OK);

        assertEquals("COMPLETED", result.get("status").asText());
        assertEquals(1, result.get("summary").get("createdRows").asInt());
        assertEquals(2, result.get("summary").get("skippedRows").asInt());
        assertEquals("CREATED", result.get("rows").get(0).get("status").asText());
        assertEquals("INVALID", result.get("rows").get(1).get("status").asText());
        assertEquals("MANAGER_ROW_INVALID", result.get("rows").get(2).get("errors").get(0).get("code").asText());
        assertTrue(employees.existsByCompanyIdAndEmployeeCodeIgnoreCase(company.getId(), code("A")));
        assertTrue(!employees.existsByCompanyIdAndEmployeeCodeIgnoreCase(company.getId(), code("C")));
    }

    @Test
    void stalePreviewIsRevalidatedAtConfirmationAndNothingIsImported() throws Exception {
        String csv = HEADER
                + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,,,,2025-01-15\n"
                + code("B") + ",Ravi,Rao,ravi-" + suffix + "@example.com,,,,,2025-01-15\n";
        JsonNode preview = upload(admin, "people.csv", csv, HttpStatus.CREATED);
        assertEquals(2, preview.get("summary").get("validRows").asInt());
        UUID importId = UUID.fromString(preview.get("id").asText());

        // Someone creates one of the employees manually between preview and confirmation.
        employees.saveAndFlush(new Employee(company.getId(), code("a"), "Manual", "Entry",
                "manual-" + suffix + "@example.com", null, null, null, null, LocalDate.of(2025, 1, 1)));

        JsonNode rejected = confirm(admin, importId, "{}", HttpStatus.OK);
        assertEquals("REJECTED", rejected.get("status").asText());
        assertEquals("DUPLICATE_EXISTING", rejected.get("rows").get(0).get("errors").get(0).get("code").asText());
        assertEquals("SKIPPED", rejected.get("rows").get(1).get("status").asText());
        assertTrue(!employees.existsByCompanyIdAndEmployeeCodeIgnoreCase(company.getId(), code("B")));
        assertEquals("Manual", employees.findAllByCompanyIdAndEmployeeCodeLowerIn(company.getId(),
                List.of(code("a").toLowerCase())).get(0).getFirstName());
    }

    @Test
    void provisioningFailureRollsBackEveryEmployeeInTheBatch() throws Exception {
        String csv = HEADER
                + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,,,,2025-01-15\n"
                + code("B") + ",Ravi,Rao,ravi-" + suffix + "@example.com,,,,,2025-01-15\n";
        UUID importId = UUID.fromString(upload(admin, "people.csv", csv, HttpStatus.CREATED).get("id").asText());
        int outboxBefore = jdbc.queryForObject(
                "select count(*) from account_token_outbox where status = 'PENDING'", Integer.class);
        doReturn(false).when(tokenDelivery).exposesDevelopmentToken();
        doCallRealMethod().doThrow(new ApiException(HttpStatus.CONFLICT, "An account already uses this employee email"))
                .when(auth).createEmployeeAccount(eq(company.getId()), any(), any(CreateEmployeeAccountRequest.class));

        JsonNode rejected = confirm(admin, importId, "{\"provisionAccounts\":true}", HttpStatus.OK);

        assertEquals("REJECTED", rejected.get("status").asText());
        assertTrue(rejected.get("failureReason").asText().startsWith("Account provisioning failed"));
        assertEquals(2, jdbc.queryForObject("select count(*) from employees where company_id = ?", Integer.class,
                company.getId()));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from user_accounts where company_id = ? and role = 'EMPLOYEE' and email like '%@example.com'",
                Integer.class, company.getId()));
        assertEquals(outboxBefore, jdbc.queryForObject(
                "select count(*) from account_token_outbox where status = 'PENDING'", Integer.class));
    }

    @Test
    void optionalProvisioningCreatesPendingAccountsWithoutExposingTokens() throws Exception {
        String csv = HEADER + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,,,,2025-01-15\n";
        UUID importId = UUID.fromString(upload(admin, "people.csv", csv, HttpStatus.CREATED).get("id").asText());
        int outboxBefore = jdbc.queryForObject(
                "select count(*) from account_token_outbox where status = 'PENDING'", Integer.class);
        doReturn(false).when(tokenDelivery).exposesDevelopmentToken();

        MvcResult result = mvc.perform(post("/api/v1/employees/imports/" + importId + "/confirm")
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"provisionAccounts\":true}"))
                .andExpect(status().isOk()).andReturn();
        String body = result.getResponse().getContentAsString();
        JsonNode view = json.readTree(body).get("data");

        assertEquals("COMPLETED", view.get("status").asText());
        assertEquals(1, view.get("summary").get("accountsProvisioned").asInt());
        assertTrue(!body.toLowerCase().contains("token"));
        Employee created = employees.findAllByCompanyIdAndEmployeeCodeLowerIn(company.getId(),
                List.of(code("A").toLowerCase())).get(0);
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from user_accounts where company_id = ? and employee_id = ? and role = 'EMPLOYEE'"
                        + " and password_hash is null and activation_token_hash is not null", Integer.class,
                company.getId(), created.getId()));
        assertEquals(outboxBefore + 1, jdbc.queryForObject(
                "select count(*) from account_token_outbox where status = 'PENDING'", Integer.class));
    }

    @Test
    void errorReportNeutralizesSpreadsheetFormulaCells() throws Exception {
        String csv = HEADER + code("A") + ",=1+1,Verma,not-an-email,,,,,2025-01-15\n";
        UUID importId = UUID.fromString(upload(admin, "people.csv", csv, HttpStatus.CREATED).get("id").asText());

        MvcResult report = mvc.perform(get("/api/v1/employees/imports/" + importId + "/error-report")
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isOk())
                .andReturn();

        assertTrue(report.getResponse().getContentAsString(StandardCharsets.UTF_8).contains(",'=1+1,"));
    }

    @Test
    void concurrentConfirmationsOfTheSameImportCreateEmployeesOnce() throws Exception {
        String csv = HEADER
                + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,,,,2025-01-15\n"
                + code("B") + ",Ravi,Rao,ravi-" + suffix + "@example.com,,,," + code("A") + ",2025-01-15\n";
        UUID importId = UUID.fromString(upload(admin, "people.csv", csv, HttpStatus.CREATED).get("id").asText());
        CurrentUser actor = current(admin);

        List<ImportView> outcomes = concurrently(
                () -> service.confirm(company.getId(), actor, importId, new ConfirmRequest(null, null)),
                () -> service.confirm(company.getId(), actor, importId, new ConfirmRequest(null, null)));

        for (ImportView outcome : outcomes) {
            assertEquals(ImportStatus.COMPLETED, outcome.status());
            assertEquals(2, outcome.summary().createdRows());
        }
        assertEquals(4, jdbc.queryForObject("select count(*) from employees where company_id = ?", Integer.class,
                company.getId()));
    }

    @Test
    void concurrentOverlappingImportsAreSerializedPerTenant() throws Exception {
        String shared = code("S") + ",Shared,Person,shared-" + suffix + "@example.com,,,,,2025-01-15\n";
        UUID first = UUID.fromString(upload(admin, "one.csv", HEADER + shared
                + code("A") + ",Only,One,one-" + suffix + "@example.com,,,,,2025-01-15\n", HttpStatus.CREATED).get("id").asText());
        UUID second = UUID.fromString(upload(hr, "two.csv", HEADER + shared
                + code("B") + ",Only,Two,two-" + suffix + "@example.com,,,,,2025-01-15\n", HttpStatus.CREATED).get("id").asText());

        List<ImportView> outcomes = concurrently(
                () -> service.confirm(company.getId(), current(admin), first, new ConfirmRequest(null, null)),
                () -> service.confirm(company.getId(), current(hr), second, new ConfirmRequest(null, null)));

        long completed = outcomes.stream().filter(o -> o.status() == ImportStatus.COMPLETED).count();
        long rejected = outcomes.stream().filter(o -> o.status() == ImportStatus.REJECTED).count();
        assertEquals(1, completed);
        assertEquals(1, rejected);
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from employees where company_id = ? and lower(employee_code) = ?", Integer.class,
                company.getId(), code("S").toLowerCase()));
        assertEquals(4, jdbc.queryForObject("select count(*) from employees where company_id = ?", Integer.class,
                company.getId()));
    }

    @Test
    void expiredPreviewCannotBeConfirmed() throws Exception {
        String csv = HEADER + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,,,,2025-01-15\n";
        UUID importId = UUID.fromString(upload(admin, "people.csv", csv, HttpStatus.CREATED).get("id").asText());
        jdbc.update("update employee_imports set expires_at = ? where id = ?",
                Timestamp.from(Instant.now().minusSeconds(60)), importId);

        mvc.perform(get("/api/v1/employees/imports/" + importId).header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("EXPIRED"));
        mvc.perform(post("/api/v1/employees/imports/" + importId + "/confirm")
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isConflict());
        assertEquals("EXPIRED", jdbc.queryForObject("select status from employee_imports where id = ?", String.class,
                importId));
        assertTrue(jdbc.queryForObject("select rows is null from employee_imports where id = ?",
                Boolean.class, importId));
        assertEquals(2, jdbc.queryForObject("select count(*) from employees where company_id = ?", Integer.class,
                company.getId()));
    }

    @Test
    void delayedRollbackOutcomeCannotOverwriteConcurrentSuccessfulConfirmation() throws Exception {
        String csv = HEADER + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,,,,2025-01-15\n";
        UUID importId = UUID.fromString(upload(admin, "people.csv", csv, HttpStatus.CREATED).get("id").asText());
        doReturn(false).when(tokenDelivery).exposesDevelopmentToken();
        doThrow(new ApiException(HttpStatus.CONFLICT, "Temporary account provisioning failure"))
                .doCallRealMethod()
                .when(auth).createEmployeeAccount(eq(company.getId()), any(),
                        any(CreateEmployeeAccountRequest.class));

        CountDownLatch outcomeEntered = new CountDownLatch(1);
        CountDownLatch releaseOutcome = new CountDownLatch(1);
        doAnswer(invocation -> {
            outcomeEntered.countDown();
            if (!releaseOutcome.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to release delayed import outcome");
            }
            return invocation.callRealMethod();
        }).when(importRepository).fail(eq(importId), eq(company.getId()), eq(ImportStatus.REJECTED),
                anyString(), any(Instant.class));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<ImportView> delayedConfirmation = executor.submit(() ->
                    service.confirm(company.getId(), current(admin), importId,
                            new ConfirmRequest(ImportMode.ALL_OR_NOTHING, true)));
            assertTrue(outcomeEntered.await(10, TimeUnit.SECONDS), "Expected the rolled-back outcome to pause");

            ImportView completed = service.confirm(company.getId(), current(hr), importId,
                    new ConfirmRequest(ImportMode.ALL_OR_NOTHING, true));
            assertEquals(ImportStatus.COMPLETED, completed.status());
            jdbc.update("update employee_imports set expires_at = ? where id = ?",
                    Timestamp.from(Instant.now().minusSeconds(60)), importId);
            importRepository.expirePending(Instant.now());

            releaseOutcome.countDown();
            assertEquals(ImportStatus.COMPLETED, delayedConfirmation.get(10, TimeUnit.SECONDS).status());
        } finally {
            releaseOutcome.countDown();
            executor.shutdownNow();
        }

        assertEquals("COMPLETED", jdbc.queryForObject(
                "select status from employee_imports where id = ? and company_id = ?", String.class,
                importId, company.getId()));
        assertEquals(3, jdbc.queryForObject("select count(*) from employees where company_id = ?", Integer.class,
                company.getId()));
    }

    @Test
    void outcomeUpdatesAreTenantScopedAndCannotReplaceTerminalStates() throws Exception {
        String csv = HEADER + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,,,,2025-01-15\n";
        UUID importId = UUID.fromString(upload(admin, "people.csv", csv, HttpStatus.CREATED).get("id").asText());
        Instant now = Instant.now();

        assertEquals(0, importRepository.fail(importId, foreignCompany.getId(), ImportStatus.FAILED,
                "wrong tenant", now));
        assertEquals(1, importRepository.fail(importId, company.getId(), ImportStatus.FAILED,
                "failed", now));
        assertEquals(0, importRepository.fail(importId, company.getId(), ImportStatus.REJECTED,
                "late rejection", now));
        assertEquals("FAILED", jdbc.queryForObject(
                "select status from employee_imports where id = ? and company_id = ?", String.class,
                importId, company.getId()));
    }

    @Test
    void rejectsMalformedFilesOversizedUploadsAndMissingColumns() throws Exception {
        upload(admin, "people.csv", "Employee Code,First Name\nA,B\n", HttpStatus.BAD_REQUEST);
        mvc.perform(multipart("/api/v1/employees/imports")
                        .file(new MockMultipartFile("file", "people.csv", "text/csv",
                                "Employee Code,First Name\nA,B\n".getBytes(StandardCharsets.UTF_8)))
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.file").value("Missing required columns: Last Name, Email, Joining Date"));
        mvc.perform(multipart("/api/v1/employees/imports")
                        .file(new MockMultipartFile("file", "broken.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                new byte[]{0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4, 5, 6}))
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.data.file").value("The file is not a readable XLSX document"));
        mvc.perform(multipart("/api/v1/employees/imports")
                        .file(new MockMultipartFile("file", "big.csv", "text/csv", new byte[5000]))
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart("/api/v1/employees/imports")
                        .file(new MockMultipartFile("file", "over-parser.csv", "text/csv", new byte[13_000]))
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(multipart("/api/v1/employees/imports")
                        .file(new MockMultipartFile("file", "huge.csv", "text/csv", new byte[20_000]))
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isPayloadTooLarge());
        mvc.perform(multipart("/api/v1/employees/imports").header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isBadRequest());
        assertEquals(0, jdbc.queryForObject("select count(*) from employee_imports where company_id = ?",
                Integer.class, company.getId()));
    }

    @Test
    void importEndpointsAreRestrictedToCompanyAdminAndHrWithinTheirTenant() throws Exception {
        String csv = HEADER + code("A") + ",Asha,Verma,asha-" + suffix + "@example.com,,,,,2025-01-15\n";
        UUID importId = UUID.fromString(upload(hr, "people.csv", csv, HttpStatus.CREATED).get("id").asText());

        for (UserAccount denied : new UserAccount[]{manager, employee}) {
            upload(denied, "people.csv", csv, HttpStatus.FORBIDDEN);
            mvc.perform(get("/api/v1/employees/imports/template").header(HttpHeaders.AUTHORIZATION, bearer(denied)))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/api/v1/employees/imports").header(HttpHeaders.AUTHORIZATION, bearer(denied)))
                    .andExpect(status().isForbidden());
            mvc.perform(post("/api/v1/employees/imports/" + importId + "/confirm")
                            .header(HttpHeaders.AUTHORIZATION, bearer(denied)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(multipart("/api/v1/employees/imports").file(new MockMultipartFile("file", "people.csv",
                "text/csv", csv.getBytes(StandardCharsets.UTF_8)))).andExpect(status().isUnauthorized());

        // Another tenant's administrator cannot see, confirm or download this import.
        mvc.perform(get("/api/v1/employees/imports/" + importId).header(HttpHeaders.AUTHORIZATION, bearer(foreignAdmin)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/employees/imports/" + importId + "/confirm")
                        .header(HttpHeaders.AUTHORIZATION, bearer(foreignAdmin)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/employees/imports/" + importId + "/error-report")
                        .header(HttpHeaders.AUTHORIZATION, bearer(foreignAdmin)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/employees/imports").header(HttpHeaders.AUTHORIZATION, bearer(foreignAdmin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.totalElements").value(0));
        assertEquals("PENDING_CONFIRMATION", jdbc.queryForObject(
                "select status from employee_imports where id = ?", String.class, importId));
    }

    @Test
    void templatesAreTenantScopedAndRoundTripThroughTheParser() throws Exception {
        MvcResult xlsx = mvc.perform(get("/api/v1/employees/imports/template?format=xlsx")
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                        org.hamcrest.Matchers.containsString("workmark-employee-import-template.xlsx")))
                .andReturn();
        try (var workbook = new org.apache.poi.xssf.usermodel.XSSFWorkbook(
                new java.io.ByteArrayInputStream(xlsx.getResponse().getContentAsByteArray()))) {
            assertEquals("Employee Code *", workbook.getSheet("Employees").getRow(0).getCell(0).getStringCellValue());
            assertEquals("Engineering", workbook.getSheet("Departments").getRow(1).getCell(0).getStringCellValue());
            assertEquals(1, workbook.getSheet("Departments").getLastRowNum());
        }

        MvcResult csv = mvc.perform(get("/api/v1/employees/imports/template?format=csv")
                        .header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isOk()).andExpect(header().string(HttpHeaders.CONTENT_TYPE, "text/csv")).andReturn();
        String template = csv.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(template.startsWith("Employee Code,First Name,Last Name,Email"));
        JsonNode preview = upload(admin, "template.csv", template, HttpStatus.CREATED);
        assertEquals("EXAMPLE_ROW", preview.get("rows").get(0).get("errors").get(0).get("code").asText());

        mvc.perform(get("/api/v1/employees/imports/limits").header(HttpHeaders.AUTHORIZATION, bearer(hr)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maxFileBytes").value(8192))
                .andExpect(jsonPath("$.data.maxRows").value(50))
                .andExpect(jsonPath("$.data.columns[0].field").value("employeeCode"));
    }

    private JsonNode upload(UserAccount actor, String fileName, String csv, HttpStatus expected) throws Exception {
        MvcResult result = mvc.perform(multipart("/api/v1/employees/imports")
                        .file(new MockMultipartFile("file", fileName, "text/csv", csv.getBytes(StandardCharsets.UTF_8)))
                        .header(HttpHeaders.AUTHORIZATION, bearer(actor)))
                .andExpect(status().is(expected.value()))
                .andReturn();
        JsonNode body = json.readTree(result.getResponse().getContentAsString());
        return expected.is2xxSuccessful() ? body.get("data") : body;
    }

    private JsonNode confirm(UserAccount actor, UUID importId, String body, HttpStatus expected) throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/employees/imports/" + importId + "/confirm")
                        .header(HttpHeaders.AUTHORIZATION, bearer(actor))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expected.value()))
                .andReturn();
        JsonNode data = json.readTree(result.getResponse().getContentAsString()).get("data");
        assertNotNull(data);
        return data;
    }

    private List<ImportView> concurrently(java.util.concurrent.Callable<ImportView> first,
                                          java.util.concurrent.Callable<ImportView> second) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Future<ImportView> one = executor.submit(() -> { start.await(); return first.call(); });
            Future<ImportView> two = executor.submit(() -> { start.await(); return second.call(); });
            start.countDown();
            return List.of(one.get(60, TimeUnit.SECONDS), two.get(60, TimeUnit.SECONDS));
        } finally {
            executor.shutdownNow();
        }
    }

    private static List<String> codes(JsonNode row) {
        List<String> codes = new java.util.ArrayList<>();
        row.get("errors").forEach(error -> codes.add(error.get("code").asText()));
        return codes;
    }

    private String code(String letter) {
        return "WM-" + letter + "-" + suffix;
    }

    private UserAccount account(UUID companyId, String name, UserRole role, UUID employeeId) {
        UserAccount account = new UserAccount(companyId, name + "@user.test", "hash", role);
        account.setEmployeeId(employeeId);
        return users.saveAndFlush(account);
    }

    private CurrentUser current(UserAccount account) {
        return new CurrentUser(account.getId(), account.getCompanyId(), account.getEmployeeId(), account.getEmail(),
                "hash", account.getRole(), account.getTokenVersion());
    }

    private String bearer(UserAccount account) {
        return "Bearer " + jwt.issue(current(account));
    }
}
