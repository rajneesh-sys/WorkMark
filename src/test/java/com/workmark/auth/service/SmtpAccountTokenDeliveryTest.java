package com.workmark.auth.service;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

import java.time.Instant;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class SmtpAccountTokenDeliveryTest {
    private FrontendLinks links() {
        return new FrontendLinks("https://app.example.com",
                new org.springframework.mock.env.MockEnvironment().withProperty("spring.profiles.active", "prod"));
    }

    @Test
    void refusesToStartWithoutRequiredStartTlsAndHostnameVerification() {
        JavaMailSender sender = mock(JavaMailSender.class);

        assertThrows(IllegalStateException.class, () -> new SmtpAccountTokenDelivery(
                sender, "no-reply@example.com", "smtp.example.com", false, true, true, links()));
        assertThrows(IllegalStateException.class, () -> new SmtpAccountTokenDelivery(
                sender, "no-reply@example.com", "smtp.example.com", true, false, true, links()));
        assertThrows(IllegalStateException.class, () -> new SmtpAccountTokenDelivery(
                sender, "no-reply@example.com", "smtp.example.com", true, true, false, links()));
    }

    @Test
    void sendsSetupTokenWithStableOutboxMessageId() throws Exception {
        JavaMailSender sender = mock(JavaMailSender.class);
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        when(sender.createMimeMessage()).thenReturn(message);
        SmtpAccountTokenDelivery delivery = new SmtpAccountTokenDelivery(
                sender, "no-reply@example.com", "smtp.example.com", true, true, true, links());

        delivery.deliver("person@example.com", "Example Person", "one-time-secret",
                Instant.parse("2026-11-24T12:00:00Z"), AccountTokenDelivery.Purpose.PASSWORD_SETUP,
                "stable-outbox-id");

        verify(sender).send(message);
        assertEquals("<stable-outbox-id@workmark>", message.getHeader("Message-ID", null));
        assertTrue(containsText(message.getContent(),
                "https://app.example.com/activate?token=one-time-secret"));
    }

    @Test
    void smtpFailureDoesNotLogSecrets(CapturedOutput output) {
        JavaMailSender sender = mock(JavaMailSender.class);
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        when(sender.createMimeMessage()).thenReturn(message);
        doThrow(new MailSendException("credential-secret activation-secret reset-secret"))
                .when(sender).send(message);
        SmtpAccountTokenDelivery delivery = new SmtpAccountTokenDelivery(
                sender, "no-reply@example.com", "smtp.example.com", true, true, true, links());

        assertThrows(MailSendException.class, () -> delivery.deliver(
                "person@example.com", "Example Person", "activation-secret", Instant.now(),
                AccountTokenDelivery.Purpose.PASSWORD_SETUP, "outbox-id"));
        assertThrows(MailSendException.class, () -> delivery.deliver(
                "person@example.com", "Example Person", "reset-secret", Instant.now(),
                AccountTokenDelivery.Purpose.PASSWORD_RESET, "outbox-id"));

        assertFalse(output.getAll().contains("credential-secret"));
        assertFalse(output.getAll().contains("activation-secret"));
        assertFalse(output.getAll().contains("reset-secret"));
    }

    @Test
    void frontendUrlRequiresHttpsExceptDevelopmentLoopback() {
        var production = new org.springframework.mock.env.MockEnvironment();
        production.setActiveProfiles("prod");
        var development = new org.springframework.mock.env.MockEnvironment();
        development.setActiveProfiles("dev");
        var stagingEnvironment = new org.springframework.mock.env.MockEnvironment();
        stagingEnvironment.setActiveProfiles("staging");
        for (var environment : java.util.List.of(production, stagingEnvironment)) {
            var exception = assertThrows(IllegalStateException.class, () -> new FrontendLinks(" ", environment));
            assertTrue(exception.getMessage().contains("WORKMARK_FRONTEND_BASE_URL"));
        }
        var invalid = assertThrows(IllegalStateException.class,
                () -> new FrontendLinks("https://user:secret@[invalid", production));
        assertFalse(invalid.getMessage().contains("secret"));
        assertNull(invalid.getCause());
        assertThrows(IllegalStateException.class, () -> new FrontendLinks("http://localhost:5173", production));
        assertThrows(IllegalStateException.class, () -> new FrontendLinks("http://example.com", development));
        var local = new FrontendLinks("http://localhost:5173", development);
        assertEquals("http://localhost:5173/reset-password?token=placeholder",
                local.tokenUrl(AccountTokenDelivery.Purpose.PASSWORD_RESET, "placeholder"));
        development.setProperty("app.frontend.local-default-url", "http://localhost:5173");
        var localWithBlankSetting = new FrontendLinks(" ", development);
        assertEquals("http://localhost:5173/activate?token=placeholder",
                localWithBlankSetting.tokenUrl(AccountTokenDelivery.Purpose.PASSWORD_SETUP, "placeholder"));
        var staging = new FrontendLinks("https://staging.example.com/", production);
        assertEquals("https://staging.example.com/activate?token=encoded%2Btoken",
                staging.tokenUrl(AccountTokenDelivery.Purpose.PASSWORD_SETUP, "encoded+token"));
    }

    @Test
    void sendsPasswordResetFrontendLink() throws Exception {
        JavaMailSender sender = mock(JavaMailSender.class);
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        when(sender.createMimeMessage()).thenReturn(message);
        SmtpAccountTokenDelivery delivery = new SmtpAccountTokenDelivery(
                sender, "no-reply@example.com", "smtp.example.com", true, true, true, links());
        delivery.deliver("person@example.com", null, "reset-placeholder",
                Instant.parse("2026-11-24T12:00:00Z"), AccountTokenDelivery.Purpose.PASSWORD_RESET);
        assertTrue(containsText(message.getContent(),
                "https://app.example.com/reset-password?token=reset-placeholder"));
    }

    private boolean containsText(Object content, String expected) throws Exception {
        if (content instanceof String text) return text.contains(expected);
        if (content instanceof jakarta.mail.Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                if (containsText(multipart.getBodyPart(i).getContent(), expected)) return true;
            }
        }
        return false;
    }
}
