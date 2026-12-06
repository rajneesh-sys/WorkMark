package com.workmark.auth.service;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
@Profile({"dev", "test"})
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
        name = "app.auth.smtp-enabled", havingValue = "false", matchIfMissing = true)
public class DevelopmentAccountTokenDelivery implements AccountTokenDelivery {
    @Override
    public String deliver(String recipient, String displayName, String token, Instant expiresAt, Purpose purpose) {
        return token;
    }

    @Override
    public boolean exposesDevelopmentToken() { return true; }
}
