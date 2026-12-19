package com.workmark.holiday.controller;

import com.workmark.testing.CloseTestContextAfterClass;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.workmark.auth.entity.UserAccount;
import com.workmark.auth.entity.UserRole;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.company.entity.Company;
import com.workmark.company.repository.CompanyRepository;
import com.workmark.employee.entity.Employee;
import com.workmark.employee.repository.EmployeeRepository;
import com.workmark.security.CurrentUser;
import com.workmark.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "app.jwt.secret=holiday-security-integration-secret-more-than-32-characters",
        "springdoc.api-docs.enabled=true"
})
@AutoConfigureMockMvc
@Testcontainers
@CloseTestContextAfterClass
class HolidayCalendarSecurityIntegrationTest {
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
    @Autowired ObjectMapper json;
    @Autowired CompanyRepository companies;
    @Autowired EmployeeRepository employees;
    @Autowired UserAccountRepository users;
    @Autowired JwtService jwt;
    @Autowired JdbcTemplate jdbc;

    Company company;
    Company foreignCompany;
    Employee foreignEmployee;
    UserAccount admin;
    UserAccount hr;
    UserAccount manager;
    UserAccount employee;
    UserAccount foreignAdmin;

    @BeforeEach
    void setUp() {
        String suffix = UUID.randomUUID().toString();
        company = companies.saveAndFlush(new Company("Company", suffix + "@company.test", null, null));
        foreignCompany = companies.saveAndFlush(new Company("Other", suffix + "@other.test", null, null));
        Employee managerEmployee = employee(company, "manager-" + suffix);
        Employee self = employee(company, "employee-" + suffix);
        foreignEmployee = employee(foreignCompany, "foreign-" + suffix);
        admin = account(company.getId(), "admin-" + suffix, UserRole.COMPANY_ADMIN, null);
        hr = account(company.getId(), "hr-" + suffix, UserRole.HR, null);
        manager = account(company.getId(), "manager-" + suffix, UserRole.MANAGER, managerEmployee.getId());
        employee = account(company.getId(), "employee-" + suffix, UserRole.EMPLOYEE, self.getId());
        foreignAdmin = account(foreignCompany.getId(), "foreign-" + suffix, UserRole.COMPANY_ADMIN, null);
    }

    private Employee employee(Company owner, String code) {
        return employees.saveAndFlush(new Employee(owner.getId(), code, "First", "Last",
                code + "@employee.test", null, null, null, null, LocalDate.of(2025, 1, 1)));
    }

    private UserAccount account(UUID companyId, String name, UserRole role, UUID employeeId) {
        UserAccount account = new UserAccount(companyId, name + "@user.test", "hash", role);
        account.setEmployeeId(employeeId);
        return users.saveAndFlush(account);
    }

    private String bearer(UserAccount account) {
        return "Bearer " + jwt.issue(new CurrentUser(account.getId(), account.getCompanyId(),
                account.getEmployeeId(), account.getEmail(), "hash", account.getRole(), account.getTokenVersion()));
    }

    private String base(UUID companyId) {
        return "/api/v1/companies/" + companyId + "/holiday-calendars";
    }

    private String calendarBody() {
        return """
                {"calendarName":"Company holidays","year":2027,"effectiveFrom":"2027-01-01"}
                """;
    }

    private UUID createCalendar(UserAccount account, UUID companyId) throws Exception {
        String body = mvc.perform(post(base(companyId)).header(HttpHeaders.AUTHORIZATION, bearer(account))
                        .contentType(MediaType.APPLICATION_JSON).content(calendarBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdBy").value(account.getId().toString()))
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json.readTree(body).get("id").asText());
    }

    @Test
    void companyAdminAndHrCreateWithRealJwtAndSameTenantCanList() throws Exception {
        UUID adminCalendar = createCalendar(admin, company.getId());
        UUID hrCalendar = createCalendar(hr, company.getId());
        for (UserAccount account : new UserAccount[]{admin, hr, manager, employee}) {
            mvc.perform(get(base(company.getId())).header(HttpHeaders.AUTHORIZATION, bearer(account)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$", hasSize(2)));
        }
        assertEquals(2, jdbc.queryForObject(
                "select count(*) from holiday_calendars where id in (?, ?)", Integer.class,
                adminCalendar, hrCalendar));
        mvc.perform(get(base(foreignCompany.getId())).header(HttpHeaders.AUTHORIZATION, bearer(foreignAdmin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void rejectsUnauthenticatedAndUnauthorizedCreatorsIncludingTenantlessSuperAdmin() throws Exception {
        UserAccount superAdmin = account(null, "super-" + UUID.randomUUID(), UserRole.SUPER_ADMIN, null);
        mvc.perform(post(base(company.getId())).contentType(MediaType.APPLICATION_JSON).content(calendarBody()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(base(company.getId())).header(HttpHeaders.AUTHORIZATION, "Bearer invalid"))
                .andExpect(status().isUnauthorized());
        for (UserAccount account : new UserAccount[]{manager, employee, superAdmin}) {
            mvc.perform(post(base(company.getId())).header(HttpHeaders.AUTHORIZATION, bearer(account))
                            .contentType(MediaType.APPLICATION_JSON).content(calendarBody()))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get(base(company.getId())).header(HttpHeaders.AUTHORIZATION, bearer(superAdmin)))
                .andExpect(status().isForbidden());
    }

    @Test
    void everyEndpointRejectsForeignCompanyIds() throws Exception {
        UUID foreignCalendar = createCalendar(foreignAdmin, foreignCompany.getId());
        String foreignBase = base(foreignCompany.getId());
        String token = bearer(admin);
        String holiday = """
                {"holidayDate":"2027-01-01","holidayName":"Holiday","holidayType":"MANDATORY"}
                """;
        String weeklyOff = "{\"dayOfWeek\":1}";
        String assignment = "{\"effectiveFrom\":\"2027-01-01\"}";

        for (String path : new String[]{
                foreignBase, foreignBase + "/active", foreignBase + "/" + foreignCalendar,
                foreignBase + "/" + foreignCalendar + "/holidays",
                foreignBase + "/" + foreignCalendar + "/holidays/2027-01-01/is-holiday",
                foreignBase + "/" + foreignCalendar + "/weekly-offs/2027-01-01/is-weekly-off",
                foreignBase + "/" + foreignCalendar + "/audit-log"}) {
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isForbidden());
        }
        for (String path : new String[]{
                foreignBase + "/" + foreignCalendar + "/publish",
                foreignBase + "/" + foreignCalendar + "/archive"}) {
            mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isForbidden());
        }
        mvc.perform(post(foreignBase).header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content(calendarBody()))
                .andExpect(status().isForbidden());
        mvc.perform(post(foreignBase + "/" + foreignCalendar + "/holidays")
                        .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(holiday))
                .andExpect(status().isForbidden());
        mvc.perform(post(foreignBase + "/" + foreignCalendar + "/weekly-offs")
                        .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(weeklyOff))
                .andExpect(status().isForbidden());
        mvc.perform(post(foreignBase + "/" + foreignCalendar + "/assignments/employee/" + foreignEmployee.getId())
                        .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON).content(assignment))
                .andExpect(status().isForbidden());
    }

    @Test
    void nestedResourcesCannotCrossTenantsEvenUnderOwnCompanyPath() throws Exception {
        UUID foreignCalendar = createCalendar(foreignAdmin, foreignCompany.getId());
        UUID ownCalendar = createCalendar(admin, company.getId());
        String ownBase = base(company.getId());
        String token = bearer(admin);
        String foreignPath = ownBase + "/" + foreignCalendar;

        for (String path : new String[]{
                foreignPath, foreignPath + "/holidays", foreignPath + "/holidays/2027-01-01/is-holiday",
                foreignPath + "/weekly-offs/2027-01-01/is-weekly-off", foreignPath + "/audit-log"}) {
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isNotFound());
        }
        for (String path : new String[]{foreignPath + "/publish", foreignPath + "/archive"}) {
            mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isNotFound());
        }
        mvc.perform(post(foreignPath + "/holidays").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"holidayDate\":\"2027-01-01\",\"holidayName\":\"Holiday\",\"holidayType\":\"MANDATORY\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post(foreignPath + "/weekly-offs").header(HttpHeaders.AUTHORIZATION, token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"dayOfWeek\":1}"))
                .andExpect(status().isNotFound());
        mvc.perform(post(foreignPath + "/assignments/employee/" + foreignEmployee.getId())
                        .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"effectiveFrom\":\"2027-01-01\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post(ownBase + "/" + ownCalendar + "/assignments/employee/" + foreignEmployee.getId())
                        .header(HttpHeaders.AUTHORIZATION, token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"effectiveFrom\":\"2027-01-01\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void sameTenantWeeklyOffAndEmployeeAssignmentRemainAvailable() throws Exception {
        UUID calendarId = createCalendar(admin, company.getId());
        String path = base(company.getId()) + "/" + calendarId;
        mvc.perform(post(path + "/weekly-offs").header(HttpHeaders.AUTHORIZATION, bearer(hr))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"dayOfWeek\":1}"))
                .andExpect(status().isCreated());
        mvc.perform(post(path + "/assignments/employee/" + employee.getEmployeeId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(hr)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"effectiveFrom\":\"2027-01-01\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assignedBy").value(hr.getId().toString()));
        mvc.perform(get(path + "/weekly-offs/2027-01-04/is-weekly-off")
                        .header(HttpHeaders.AUTHORIZATION, bearer(employee)))
                .andExpect(status().isOk()).andExpect(jsonPath("$").value(true));
    }

    @Test
    void publishAndArchiveRecordAuthenticatedActor() throws Exception {
        UUID calendarId = createCalendar(admin, company.getId());
        String path = base(company.getId()) + "/" + calendarId;
        mvc.perform(post(path + "/holidays").header(HttpHeaders.AUTHORIZATION, bearer(admin))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"holidayDate\":\"2027-01-01\",\"holidayName\":\"Holiday\",\"holidayType\":\"MANDATORY\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post(path + "/publish").header(HttpHeaders.AUTHORIZATION, bearer(hr)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedBy").value(hr.getId().toString()));
        mvc.perform(post(path + "/archive").header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedBy").value(admin.getId().toString()));
        assertEquals(hr.getId(), jdbc.queryForObject(
                "select changed_by from holiday_calendar_audit_log where calendar_id = ? and action = 'PUBLISH'",
                UUID.class, calendarId));
        assertEquals(admin.getId(), jdbc.queryForObject(
                "select changed_by from holiday_calendar_audit_log where calendar_id = ? and action = 'ARCHIVE'",
                UUID.class, calendarId));
    }

    @Test
    void openApiStillExposesHolidayPathsAndDirectDtoResponses() throws Exception {
        String content = mvc.perform(get("/v3/api-docs").header(HttpHeaders.AUTHORIZATION, bearer(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode paths = json.readTree(content).path("paths");
        JsonNode root = paths.path("/api/v1/companies/{companyId}/holiday-calendars");
        assertEquals(true, root.path("post").path("responses").has("201"));
        assertEquals(true, root.path("get").path("responses").has("200"));
        assertEquals(true, paths.path("/api/v1/companies/{companyId}/holiday-calendars/{calendarId}/holidays")
                .path("post").path("responses").has("201"));
    }
}
