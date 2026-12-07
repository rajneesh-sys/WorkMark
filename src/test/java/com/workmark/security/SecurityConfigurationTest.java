package com.workmark.security;

import org.junit.jupiter.api.Test;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class SecurityConfigurationTest {
    private final SecurityConfiguration configuration = new SecurityConfiguration();
    private final MockEnvironment development = new MockEnvironment().withProperty("spring.profiles.active", "dev");

    @Test
    void corsUsesExactConfiguredOriginsWithoutCredentials() {
        var source = configuration.corsConfigurationSource("https://workmark.example, https://admin.example", development);
        CorsConfiguration cors = source.getCorsConfiguration(
                new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/employees"));

        assertEquals(java.util.List.of("https://workmark.example", "https://admin.example"),
                cors.getAllowedOrigins());
        assertFalse(cors.getAllowCredentials());
        assertTrue(cors.getAllowedMethods().contains("OPTIONS"));
    }

    @Test
    void corsRejectsWildcardOrigins() {
        assertThrows(IllegalStateException.class, () -> configuration.corsConfigurationSource("*", development));
    }

    @Test
    void configuredLocalOriginWorksInDevelopment() {
        var source = configuration.corsConfigurationSource("http://localhost:5173", development);
        var cors = source.getCorsConfiguration(
                new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/employees"));
        assertEquals("http://localhost:5173", cors.checkOrigin("http://localhost:5173"));
        assertNull(cors.checkOrigin("http://localhost:5174"));
    }

    @Test
    void productionRejectsLoopbackAndInvalidOrigins() {
        var production = new MockEnvironment().withProperty("spring.profiles.active", "prod");
        for (String origin : java.util.List.of("http://localhost:5173", "https://localhost",
                "https://localhost.", "https://127.0.0.1", "https://[::1]",
                "https://[0:0:0:0:0:0:0:1]", "https://*.workmark.in",
                "https://workmark.in/path", "http://workmark.in")) {
            assertThrows(IllegalStateException.class, () -> configuration.corsConfigurationSource(origin, production));
        }
        var source = configuration.corsConfigurationSource("https://workmark.in,https://www.workmark.in", production);
        var cors = source.getCorsConfiguration(
                new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/employees"));
        assertEquals("https://www.workmark.in", cors.checkOrigin("https://www.workmark.in"));
        assertNull(cors.checkOrigin("https://other.workmark.in"));
    }
}
