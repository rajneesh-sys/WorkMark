package com.workmark.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.workmark.auth.service.ClientIpResolver;
import com.workmark.auth.service.PasswordResetRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class PasswordResetBoundaryFilterTest {
    @Test
    void rejectsUnknownLengthBodiesBeforeTheyReachEitherEndpoint() throws Exception {
        PasswordResetRateLimiter limiter = mock(PasswordResetRateLimiter.class);
        ClientIpResolver resolver = mock(ClientIpResolver.class);
        when(resolver.resolve(any())).thenReturn("192.0.2.1");
        when(limiter.tryAcquireConfirmation(anyString())).thenReturn(true);
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        PasswordResetBoundaryFilter filter = new PasswordResetBoundaryFilter(limiter, resolver, mapper);
        for (String path : new String[]{"/api/v1/auth/password-reset/request", "/api/v1/auth/password-reset/confirm"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", path) {
                @Override public long getContentLengthLong() { return -1; }
            };
            request.setContentType(MediaType.APPLICATION_JSON_VALUE);
            request.addHeader("Transfer-Encoding", "chunked");
            request.setContent(new byte[4097]);
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());
            assertEquals(413, response.getStatus());
        }
        verify(limiter).tryAcquireConfirmation("192.0.2.1");
    }
}
