package com.workmark.security;

import com.workmark.auth.controller.AuthController;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.auth.service.AuthService;
import com.workmark.auth.service.ClientIpResolver;
import com.workmark.auth.service.CustomUserDetailsService;
import com.workmark.auth.service.FrontendLinks;
import com.workmark.auth.service.AccountTokenDelivery;
import com.workmark.auth.service.PasswordResetRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AuthController.class, properties = {
        "WORKMARK_FRONTEND_BASE_URL=https://app.example.com",
        "CORS_ALLOWED_ORIGINS=https://app.example.com"
})
@Import({SecurityConfiguration.class, JwtAuthenticationFilter.class, FrontendLinks.class})
@ActiveProfiles("prod")
class ProductionCorsIntegrationTest {
    @Autowired MockMvc mockMvc;
    @Autowired FrontendLinks frontendLinks;
    @MockitoBean AuthService authService;
    @MockitoBean ClientIpResolver clientIpResolver;
    @MockitoBean PasswordResetRateLimiter passwordResetRateLimiter;
    @MockitoBean CurrentTenant currentTenant;
    @MockitoBean CustomUserDetailsService userDetailsService;
    @MockitoBean JwtService jwtService;
    @MockitoBean UserAccountRepository users;

    @Test
    void productionProfileUsesConfiguredEmailLinkOrigin() {
        assertEquals("https://app.example.com/activate?token=example",
                frontendLinks.tokenUrl(AccountTokenDelivery.Purpose.PASSWORD_SETUP, "example"));
        assertEquals("https://app.example.com/reset-password?token=example",
                frontendLinks.tokenUrl(AccountTokenDelivery.Purpose.PASSWORD_RESET, "example"));
    }

    @Test
    void productionOriginPreflightAllowsBearerHeadersWithoutAuthenticating() throws Exception {
        mockMvc.perform(options("/api/v1/auth/me")
                        .header(HttpHeaders.ORIGIN, "https://app.example.com")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://app.example.com"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString("authorization")))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));

        mockMvc.perform(get("/api/v1/auth/me").header(HttpHeaders.ORIGIN, "https://app.example.com"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://app.example.com"));
    }

    @Test
    void unlistedAndLocalOriginsAreRejected() throws Exception {
        for (String origin : new String[]{"https://other.example.com", "https://evil.example",
                "http://localhost:5173"}) {
            mockMvc.perform(options("/api/v1/auth/me")
                            .header(HttpHeaders.ORIGIN, origin)
                            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization"))
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        }
    }

    @Test
    void secureApiResponsesKeepSecurityHeadersAndDoNotCreateCookies() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me").secure(true))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Content-Security-Policy", containsString("connect-src 'self'")))
                .andExpect(header().string("Content-Security-Policy",
                        containsString("script-src 'self'; style-src 'self';")))
                .andExpect(header().string("Strict-Transport-Security", containsString("max-age=")))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("Referrer-Policy", "no-referrer"))
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE));
    }
}
