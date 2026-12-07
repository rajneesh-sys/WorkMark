package com.workmark.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.workmark.auth.service.ClientIpResolver;
import com.workmark.auth.service.PasswordResetRateLimiter;
import com.workmark.common.response.ApiResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

final class PasswordResetBoundaryFilter extends OncePerRequestFilter {
    private static final String REQUEST_PATH = "/api/v1/auth/password-reset/request";
    private static final String CONFIRM_PATH = "/api/v1/auth/password-reset/confirm";
    private static final int MAX_BODY_BYTES = 4096;
    private final PasswordResetRateLimiter limiter;
    private final ClientIpResolver ipResolver;
    private final ObjectMapper objectMapper;
    private final UrlPathHelper pathHelper = new UrlPathHelper();

    PasswordResetBoundaryFilter(PasswordResetRateLimiter limiter, ClientIpResolver ipResolver, ObjectMapper objectMapper) {
        this.limiter = limiter;
        this.ipResolver = ipResolver;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = pathHelper.getPathWithinApplication(request);
        if (!"POST".equals(request.getMethod()) || (!REQUEST_PATH.equals(path) && !CONFIRM_PATH.equals(path))) {
            chain.doFilter(request, response);
            return;
        }
        if (CONFIRM_PATH.equals(path) && !limiter.tryAcquireConfirmation(ipResolver.resolve(request))) {
            reject(response, HttpStatus.TOO_MANY_REQUESTS, "Too many password reset attempts");
            return;
        }
        if (request.getContentLengthLong() > MAX_BODY_BYTES) {
            reject(response, HttpStatus.PAYLOAD_TOO_LARGE, "Password reset request body is too large");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            reject(response, HttpStatus.PAYLOAD_TOO_LARGE, "Password reset request body is too large");
            return;
        }
        chain.doFilter(new BufferedRequest(request, body), response);
    }

    private void reject(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), new ApiResponse<>(false, message, null, Instant.now()));
    }

    private static final class BufferedRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        private BufferedRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream input = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public int read() { return input.read(); }
                @Override public boolean isFinished() { return input.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("Non-blocking input is not supported");
                }
            };
        }

        @Override
        public BufferedReader getReader() throws IOException {
            String encoding = getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(),
                    encoding == null ? StandardCharsets.UTF_8.name() : encoding));
        }
    }
}
