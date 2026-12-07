package com.workmark.security;

import com.workmark.auth.controller.AuthController;
import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.auth.service.AuthService;
import com.workmark.auth.service.ClientIpResolver;
import com.workmark.auth.service.CustomUserDetailsService;
import com.workmark.auth.service.AccountTokenDelivery;
import com.workmark.auth.service.FrontendLinks;
import com.workmark.auth.service.PasswordResetRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AuthController.class)
@Import({SecurityConfiguration.class, JwtAuthenticationFilter.class, FrontendLinks.class})
@ActiveProfiles("dev")
class DevelopmentCorsIntegrationTest {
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
    void defaultLocalOriginCanPreflightBearerRequests() throws Exception {
        assertEquals("http://localhost:5173/activate?token=example",
                frontendLinks.tokenUrl(AccountTokenDelivery.Purpose.PASSWORD_SETUP, "example"));
        mockMvc.perform(options("/api/v1/auth/me")
                        .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173"))
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
    }
}
