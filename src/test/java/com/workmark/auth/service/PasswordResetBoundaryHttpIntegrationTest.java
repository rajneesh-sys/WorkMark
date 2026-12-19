package com.workmark.auth.service;

import com.workmark.testing.CloseTestContextAfterClass;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.jwt.secret=reset-boundary-integration-secret-with-more-than-32-characters",
        "app.auth.outbox.encryption-key=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=",
        "app.auth.password-reset-requests.async-enabled=false",
        "app.auth.login-rate-limit.trusted-proxies=192.0.2.0/24",
        "app.frontend.base-url=https://frontend.example.test",
        "app.cors.allowed-origins=https://frontend.example.test",
        "app.mail.from=noreply@example.test",
        "spring.mail.host=mail.example.test",
        "spring.datasource.hikari.data-source-properties.sslmode=disable"
})
@AutoConfigureMockMvc
@Testcontainers
@ActiveProfiles("prod")
@CloseTestContextAfterClass
class PasswordResetBoundaryHttpIntegrationTest {
    private static final String REQUEST = "/api/v1/auth/password-reset/request";
    private static final String CONFIRM = "/api/v1/auth/password-reset/confirm";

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
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired PasswordResetRequestQueue queue;
    @MockitoBean AccountTokenDelivery delivery;
    @MockitoBean AccountTokenOutboxWorker deliveryWorker;
    @MockitoBean PasswordResetRequestWorker requestWorker;
    private String email;
    private UUID userId;

    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM password_reset_request_queue");
        jdbc.update("UPDATE password_reset_request_queue_state SET pending_count=0");
        jdbc.update("DELETE FROM password_reset_attempt_buckets");
        jdbc.update("DELETE FROM account_token_outbox");
        UUID companyId = UUID.randomUUID();
        userId = UUID.randomUUID();
        email = userId + "@example.com";
        jdbc.update("""
                INSERT INTO companies(id, company_name, email, status, time_zone_id, created_at, updated_at)
                VALUES (?, 'Boundary test', ?, 'ACTIVE', 'UTC', now(), now())
                """, companyId, companyId + "@example.com");
        jdbc.update("""
                INSERT INTO user_accounts(id, company_id, display_name, email, password_hash, role, active,
                                          token_version, row_version, created_at, updated_at)
                VALUES (?, ?, 'Boundary user', ?, ?, 'COMPANY_ADMIN', true, 0, 0, now(), now())
                """, userId, companyId, email, encoder.encode("OldSecurePass!789"));
    }

    @Test
    void disabledProductionIntakeIsGenericAndDoesNotPreventQueueDraining() throws Exception {
        var known = request(email);
        var unknown = request(UUID.randomUUID() + "@example.com");
        assertEquals(503, known.getStatus());
        assertEquals(503, unknown.getStatus());
        assertEquals(json.readTree(known.getContentAsString()).path("message"),
                json.readTree(unknown.getContentAsString()).path("message"));
        assertFalse(known.getContentAsString().contains(email));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM password_reset_attempt_buckets", Integer.class));
        queue.enqueue(email);
        assertEquals(1, queue.processPendingBatch());
        assertNotNull(jdbc.queryForObject("SELECT password_reset_token_hash FROM user_accounts WHERE id=?",
                String.class, userId));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM account_token_outbox", Integer.class));
    }

    @Test
    void malformedConfirmationsAreThrottledBeforeParsingAndKeepSecurityHeaders() throws Exception {
        for (int i = 0; i < 10; i++) {
            mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content("{")
                            .with(request -> { request.setRemoteAddr("198.51.100.1"); return request; }))
                    .andExpect(status().isBadRequest());
        }
        String response = mvc.perform(post(CONFIRM).secure(true).header("Origin", "https://frontend.example.test")
                        .contentType(MediaType.APPLICATION_JSON).content("{")
                        .with(request -> { request.setRemoteAddr("198.51.100.1"); return request; }))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://frontend.example.test"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(response.contains("{\"token\""));
        mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content("{")
                        .with(request -> { request.setRemoteAddr("198.51.100.2"); return request; }))
                .andExpect(status().isBadRequest());
    }

    @Test
    void confirmationAdmissionIsAtomicAtTheHttpBoundary() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(20)) {
            var tasks = java.util.stream.IntStream.range(0, 20).mapToObj(index -> executor.submit(() -> {
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content("{")
                                .with(request -> { request.setRemoteAddr("198.51.100.5"); return request; }))
                        .andReturn().getResponse().getStatus();
            })).toList();
            start.countDown();
            int admitted = 0;
            int blocked = 0;
            for (var task : tasks) {
                int status = task.get(60, TimeUnit.SECONDS);
                if (status == 400) admitted++;
                if (status == 429) blocked++;
            }
            assertEquals(10, admitted);
            assertEquals(10, blocked);
        }
    }

    @Test
    void confirmationUsesOnlyTrustedForwardingHeaders() throws Exception {
        for (int i = 0; i < 10; i++) {
            mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content("{")
                            .header("X-Forwarded-For", "203.0.113." + (i + 1))
                            .with(request -> { request.setRemoteAddr("198.51.100.7"); return request; }))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content("{")
                        .header("X-Forwarded-For", "203.0.113.99")
                        .with(request -> { request.setRemoteAddr("198.51.100.7"); return request; }))
                .andExpect(status().isTooManyRequests());
        mvc.perform(post(CONFIRM).contentType(MediaType.APPLICATION_JSON).content("{")
                        .header("X-Forwarded-For", "203.0.113.99")
                        .with(request -> { request.setRemoteAddr("192.0.2.1"); return request; }))
                .andExpect(status().isBadRequest());
    }

    @Test
    void bothEndpointsEnforceFourKibibytesIncludingUtf8Bytes() throws Exception {
        for (String path : new String[]{REQUEST, CONFIRM}) {
            String body = path.equals(REQUEST) ? "{\"email\":\"unknown@example.com\"}"
                    : "{\"token\":\"" + "A".repeat(43) + "\",\"newPassword\":\"NewSecurePass!789\"}";
            String exact = body + " ".repeat(4096 - body.getBytes(StandardCharsets.UTF_8).length);
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(exact))
                    .andExpect(status().is(path.equals(REQUEST) ? 503 : 400));
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(exact + " "))
                    .andExpect(status().isPayloadTooLarge());
            String multiByte = body + " ".repeat(4095 - body.length()) + "é";
            assertEquals(4097, multiByte.getBytes(StandardCharsets.UTF_8).length);
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(multiByte))
                    .andExpect(status().isPayloadTooLarge());
        }
    }

    @Test
    void encodedEndpointPathsCannotBypassTheBodyLimit() throws Exception {
        for (String path : new String[]{"/api/v1/auth/password-reset/requ%65st",
                "/api/v1/auth/password-reset/conf%69rm"}) {
            mvc.perform(post(java.net.URI.create(path)).contentType(MediaType.APPLICATION_JSON)
                            .content("x".repeat(4097)))
                    .andExpect(status().isPayloadTooLarge());
        }
    }

    @Test
    void realChunkedRequestsEnforceTheByteLimit() throws Exception {
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        for (String path : new String[]{REQUEST, CONFIRM}) {
            String jsonBody = path.equals(REQUEST) ? "{\"email\":\"unknown@example.com\"}"
                    : "{\"token\":\"" + "A".repeat(43) + "\",\"newPassword\":\"NewSecurePass!789\"}";
            byte[] exact = (jsonBody + " ".repeat(4096 - jsonBody.length())).getBytes(StandardCharsets.UTF_8);
            byte[] oversized = java.util.Arrays.copyOf(exact, 4097);
            for (byte[] bytes : new byte[][]{exact, oversized}) {
                var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)))
                        .build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                assertEquals(bytes.length == 4097 ? 413 : path.equals(REQUEST) ? 503 : 400,
                        response.statusCode());
            }
        }
    }

    private org.springframework.mock.web.MockHttpServletResponse request(String address) throws Exception {
        return mvc.perform(post(REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", address))))
                .andReturn().getResponse();
    }
}
