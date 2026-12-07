package com.workmark.security;

import com.workmark.auth.service.CustomUserDetailsService;
import com.workmark.common.response.ApiResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.math.BigInteger;
import java.net.URI;
import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfiguration {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    DaoAuthenticationProvider authenticationProvider(CustomUserDetailsService userDetailsService,
                                                       PasswordEncoder passwordEncoder) {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder);
        return provider;
    }

    @Bean
    AuthenticationManager authenticationManager(DaoAuthenticationProvider authenticationProvider) {
        return new ProviderManager(authenticationProvider);
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(
            @Value("${app.cors.allowed-origins:}") String configuredOrigins, Environment environment) {
        List<String> origins = Arrays.stream(configuredOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();
        if (origins.contains("*")) {
            throw new IllegalStateException("CORS origins must be explicit; wildcard origins are not supported");
        }
        if (environment.acceptsProfiles(Profiles.of("prod", "staging"))) {
            if (origins.isEmpty()) {
                throw new IllegalStateException("CORS_ALLOWED_ORIGINS is required in production and staging");
            }
            for (String origin : origins) {
                URI uri;
                try {
                    uri = URI.create(origin);
                } catch (IllegalArgumentException exception) {
                    throw new IllegalStateException("CORS origins must be valid HTTPS origins");
                }
                String host = uri.getHost();
                if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null
                        || isLoopbackHost(host)
                        || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                        || !uri.getRawPath().isEmpty() || uri.getRawAuthority().endsWith(":")
                        || uri.getPort() > 65535 || origin.contains("*")) {
                    throw new IllegalStateException("Production CORS origins must be explicit non-loopback HTTPS origins");
                }
            }
        }
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        configuration.setAllowCredentials(false);
        configuration.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    private boolean isLoopbackHost(String host) {
        String normalized = host.toLowerCase(java.util.Locale.ROOT);
        if (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        if (normalized.equals("localhost") || normalized.endsWith(".localhost")) {
            return true;
        }
        if (normalized.startsWith("[")) {
            String address = normalized.substring(1, normalized.length() - 1);
            if (address.contains("%")) {
                throw new IllegalStateException("IPv6 zone identifiers are not allowed in CORS origins");
            }
            int lastColon = address.lastIndexOf(':');
            String tail = address.substring(lastColon + 1);
            if (tail.contains(".")) {
                String[] octets = tail.split("\\.");
                int high = Integer.parseInt(octets[0]) * 256 + Integer.parseInt(octets[1]);
                int low = Integer.parseInt(octets[2]) * 256 + Integer.parseInt(octets[3]);
                address = address.substring(0, lastColon + 1)
                        + Integer.toHexString(high) + ":" + Integer.toHexString(low);
            }
            String[] halves = address.split("::", -1);
            String[] left = halves[0].isEmpty() ? new String[0] : halves[0].split(":");
            String[] right = halves.length == 1 || halves[1].isEmpty()
                    ? new String[0] : halves[1].split(":");
            BigInteger numeric = BigInteger.ZERO;
            for (String group : left) {
                numeric = numeric.shiftLeft(16).or(new BigInteger(group, 16));
            }
            numeric = numeric.shiftLeft(16 * (8 - left.length - right.length));
            for (String group : right) {
                numeric = numeric.shiftLeft(16).or(new BigInteger(group, 16));
            }
            return numeric.equals(BigInteger.ONE)
                    || (numeric.shiftRight(32).equals(BigInteger.valueOf(0xffff))
                        && numeric.shiftRight(24).and(BigInteger.valueOf(0xff)).intValue() == 127);
        }
        if (normalized.matches("(?:0x[0-9a-f]+|[0-9]+)(?:\\.(?:0x[0-9a-f]+|[0-9]+))*")) {
            String[] octets = normalized.split("\\.");
            if (!normalized.matches("[0-9.]+") || octets.length != 4 || Arrays.stream(octets)
                    .anyMatch(octet -> octet.length() > 1 && octet.startsWith("0"))) {
                throw new IllegalStateException("CORS IP origins must use canonical IPv4 notation");
            }
            return octets[0].equals("127");
        }
        return false;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationFilter jwtFilter,
                                            DaoAuthenticationProvider authenticationProvider,
                                            ObjectMapper objectMapper,
                                            CorsConfigurationSource corsConfigurationSource,
                                            @Value("${app.api-docs.public:false}") boolean swaggerPublic)
            throws Exception {
        http.csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .headers(headers -> headers
                        .frameOptions(frame -> frame.deny())
                        .contentTypeOptions(contentType -> {})
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; base-uri 'self'; object-src 'none'; "
                                        + "frame-ancestors 'none'; form-action 'self'; "
                                        + "script-src 'self' 'unsafe-inline'; "
                                        + "style-src 'self' 'unsafe-inline'; img-src 'self' data:; "
                                        + "font-src 'self' data:; connect-src 'self'"))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                                "camera=(), microphone=(), geolocation=(), payment=(), usb=()"))
                        .referrerPolicy(referrer -> referrer
                                .policy(org.springframework.security.web.header.writers
                                        .ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .httpStrictTransportSecurity(hsts -> hsts
                                .includeSubDomains(true)
                                .preload(true)))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authenticationProvider(authenticationProvider)
                .authorizeHttpRequests(auth -> {
                    auth.requestMatchers("/api/v1/auth/login", "/api/v1/auth/activate",
                            "/api/v1/auth/password-reset/request", "/api/v1/auth/password-reset/confirm",
                            "/actuator/health/**", "/actuator/info").permitAll();
                    auth.requestMatchers("/actuator/metrics", "/actuator/metrics/**")
                            .hasRole("SUPER_ADMIN");
                    if (swaggerPublic) {
                        auth.requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll();
                    }
                    auth.anyRequest().authenticated();
                })
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) -> {
                            response.setStatus(HttpStatus.UNAUTHORIZED.value());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            objectMapper.writeValue(response.getOutputStream(),
                                    new ApiResponse<>(false, "Authentication is required", null,
                                            java.time.Instant.now()));
                        })
                        .accessDeniedHandler((request, response, exception) -> {
                            response.setStatus(HttpStatus.FORBIDDEN.value());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            objectMapper.writeValue(response.getOutputStream(),
                                    new ApiResponse<>(false, "Access is forbidden", null,
                                            java.time.Instant.now()));
                        }))
                .addFilterBefore(jwtFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
