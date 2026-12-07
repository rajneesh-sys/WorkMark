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
                "https://a.localhost.", "https://127.0.0.2", "https://[::1]",
                "https://[0:0:0:0:0:0:0:1]", "https://[::ffff:127.0.0.1]",
                "https://[::ffff:7f00:1]", "https://2130706433", "https://0x7f000001",
                "https://[fe80::1%25eth0]",
                "https://*.example.com", "https://app.example.com/path",
                "https://user@app.example.com", "https://app.example.com?query=x",
                "https://app.example.com#fragment", "https://app.example.com:",
                "https://app.example.com:65536", "http://app.example.com")) {
            assertThrows(IllegalStateException.class, () -> configuration.corsConfigurationSource(origin, production));
        }
        var source = configuration.corsConfigurationSource(
                "https://app.example.com,https://admin.example.com,https://[2001:db8::1],"
                        + "https://[::ffff:192.0.2.1],https://192.0.2.1",
                production);
        var cors = source.getCorsConfiguration(
                new org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/employees"));
        assertEquals("https://admin.example.com", cors.checkOrigin("https://admin.example.com"));
        assertNull(cors.checkOrigin("https://other.example.com"));
    }

    @Test
    void malformedOriginDoesNotLeakItsValueInTheException() {
        var production = new MockEnvironment().withProperty("spring.profiles.active", "prod");
        var exception = assertThrows(IllegalStateException.class,
                () -> configuration.corsConfigurationSource("https://user:secret@[invalid", production));
        assertFalse(exception.getMessage().contains("secret"));
        assertNull(exception.getCause());
    }

    @Test
    void productionAndStagingRequireOrigins() {
        for (String profile : java.util.List.of("prod", "staging")) {
            var environment = new MockEnvironment().withProperty("spring.profiles.active", profile);
            for (String value : java.util.List.of("", "  ", ", ,")) {
                var exception = assertThrows(IllegalStateException.class,
                        () -> configuration.corsConfigurationSource(value, environment));
                assertTrue(exception.getMessage().contains("CORS_ALLOWED_ORIGINS"));
            }
        }
    }
}
