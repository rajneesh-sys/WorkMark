package com.workmark.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.workmark.auth.service.CustomUserDetailsService;
import com.workmark.auth.service.FrontendLinks;
import com.workmark.auth.service.ClientIpResolver;
import com.workmark.auth.service.PasswordResetRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import com.workmark.auth.service.AccountTokenDelivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ProductionConfigurationStartupTest {
    @Test
    void testProfileLoadsLocalFrontendDefaultFromConfiguration() {
        new ApplicationContextRunner()
                .withInitializer(application -> application.getEnvironment().setActiveProfiles("test"))
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(FrontendLinks.class)
                .run(application -> {
                    assertThat(application).hasNotFailed();
                    assertThat(application.getBean(FrontendLinks.class)
                            .tokenUrl(AccountTokenDelivery.Purpose.PASSWORD_SETUP, "example"))
                            .isEqualTo("http://localhost:5173/activate?token=example");
                });
    }

    private WebApplicationContextRunner context(String profile) {
        return new WebApplicationContextRunner()
                .withInitializer(application -> application.getEnvironment().setActiveProfiles(profile))
                .withConfiguration(AutoConfigurations.of(SecurityAutoConfiguration.class, WebMvcAutoConfiguration.class))
                .withUserConfiguration(SecurityConfiguration.class, FrontendLinks.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(CustomUserDetailsService.class, () -> mock(CustomUserDetailsService.class))
                .withBean(ClientIpResolver.class, () -> mock(ClientIpResolver.class))
                .withBean(PasswordResetRateLimiter.class, () -> mock(PasswordResetRateLimiter.class))
                .withBean(JwtAuthenticationFilter.class, () -> mock(JwtAuthenticationFilter.class));
    }

    @Test
    void productionAndStagingFailStartupWhenRequiredOriginsAreMissingOrInvalid() {
        for (String profile : new String[]{"prod", "staging"}) {
            context(profile).withPropertyValues("app.frontend.base-url=https://app.example.com")
                    .run(application -> {
                        assertThat(application).hasFailed();
                        assertThat(application.getStartupFailure()).hasStackTraceContaining("CORS_ALLOWED_ORIGINS is required");
                    });
            context(profile).withPropertyValues("app.frontend.base-url=https://app.example.com",
                            "app.cors.allowed-origins= ")
                    .run(application -> {
                        assertThat(application).hasFailed();
                        assertThat(application.getStartupFailure()).hasStackTraceContaining("CORS_ALLOWED_ORIGINS is required");
                    });
            context(profile).withPropertyValues("app.frontend.base-url=https://app.example.com",
                            "app.cors.allowed-origins=http://localhost:5173")
                    .run(application -> {
                        assertThat(application).hasFailed();
                        assertThat(application.getStartupFailure()).hasStackTraceContaining("CORS origins must be");
                    });
            context(profile).withPropertyValues("app.frontend.base-url= ",
                            "app.cors.allowed-origins=https://app.example.com")
                    .run(application -> {
                        assertThat(application).hasFailed();
                        assertThat(application.getStartupFailure()).hasStackTraceContaining("WORKMARK_FRONTEND_BASE_URL is required");
                    });
            context(profile).withPropertyValues("app.cors.allowed-origins=https://app.example.com")
                    .run(application -> {
                        assertThat(application).hasFailed();
                        assertThat(application.getStartupFailure()).hasStackTraceContaining("WORKMARK_FRONTEND_BASE_URL is required");
                    });
            context(profile).withPropertyValues("app.frontend.base-url=http://app.example.com",
                            "app.cors.allowed-origins=https://app.example.com")
                    .run(application -> {
                        assertThat(application).hasFailed();
                        assertThat(application.getStartupFailure()).hasStackTraceContaining("WORKMARK_FRONTEND_BASE_URL must be an HTTPS origin");
                    });
            context(profile).withPropertyValues("app.frontend.base-url=https://app.example.com",
                            "app.cors.allowed-origins=https://app.example.com")
                    .run(application -> assertThat(application).hasNotFailed());
        }
    }
}
