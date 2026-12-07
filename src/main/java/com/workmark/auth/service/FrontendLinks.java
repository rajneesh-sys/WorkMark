package com.workmark.auth.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

import java.net.URI;

@Component
public class FrontendLinks {
    private final String baseUrl;

    public FrontendLinks(@Value("${app.frontend.base-url:}") String configured, Environment environment) {
        boolean localProfile = environment.acceptsProfiles(Profiles.of("dev", "test"))
                && !environment.acceptsProfiles(Profiles.of("prod", "staging"));
        String value = configured.isBlank() && localProfile
                ? environment.getProperty("app.frontend.local-default-url", "") : configured;
        if (value.isBlank()) {
            throw new IllegalStateException("WORKMARK_FRONTEND_BASE_URL is required");
        }
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("Invalid WORKMARK_FRONTEND_BASE_URL");
        }
        String host = uri.getHost();
        boolean loopback = "localhost".equalsIgnoreCase(host) || "127.0.0.1".equals(host)
                || "[::1]".equals(host) || "::1".equals(host);
        if (host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))
                || !("https".equalsIgnoreCase(uri.getScheme())
                     || (localProfile && loopback && "http".equalsIgnoreCase(uri.getScheme())))) {
            throw new IllegalStateException("WORKMARK_FRONTEND_BASE_URL must be an HTTPS origin "
                    + "(HTTP is allowed only for development loopback)");
        }
        this.baseUrl = value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    public String tokenUrl(AccountTokenDelivery.Purpose purpose, String token) {
        String path = purpose == AccountTokenDelivery.Purpose.PASSWORD_SETUP ? "/activate" : "/reset-password";
        return baseUrl + path + "?token=" + java.net.URLEncoder.encode(token, java.nio.charset.StandardCharsets.UTF_8);
    }
}
