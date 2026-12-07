package com.workmark.auth.service;

import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile({"prod", "staging"})
public class PasswordResetRequestWorker {
    private final PasswordResetRequestQueue queue;

    public PasswordResetRequestWorker(PasswordResetRequestQueue queue) {
        this.queue = queue;
    }

    @Scheduled(fixedDelayString = "${app.auth.password-reset-requests.poll-interval-ms:10000}")
    public void processRequests() {
        queue.processPendingBatch();
    }
}
