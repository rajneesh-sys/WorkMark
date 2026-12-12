package com.workmark.reporting;

import com.workmark.auth.repository.UserAccountRepository;
import com.workmark.auth.service.CustomUserDetailsService;
import com.workmark.auth.entity.UserRole;
import com.workmark.common.exception.ApiException;
import com.workmark.security.CurrentUser;
import com.workmark.security.JwtService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
class ExportAuthorization {
    private final JwtService tokens;
    private final CustomUserDetailsService users;
    private final UserAccountRepository accounts;
    private final NamedParameterJdbcTemplate jdbc;
    private final ExportProperties properties;

    ExportAuthorization(JwtService tokens, CustomUserDetailsService users, UserAccountRepository accounts,
                        NamedParameterJdbcTemplate jdbc, ExportProperties properties) {
        this.tokens = tokens;
        this.users = users;
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public void verify(String token, CurrentUser original, ExportReportType type,
                       MultiValueMap<String, String> filters, List<UUID> scope) {
        jdbc.queryForObject("select set_config('statement_timeout', :timeout, true)",
                new MapSqlParameterSource("timeout", (properties.getQueryTimeoutSeconds() * 1000L) + "ms"),
                String.class);
        Claims claims;
        CurrentUser current;
        try {
            claims = tokens.parse(token);
            current = users.loadById(original.getId());
        } catch (JwtException | IllegalArgumentException | UsernameNotFoundException exception) {
            throw unauthorized();
        }
        Integer tokenVersion = claims.get("ver", Integer.class);
        if (!original.getId().toString().equals(claims.getSubject())
                || tokenVersion == null || tokenVersion != original.getTokenVersion()
                || current.getTokenVersion() != tokenVersion
                || !Objects.equals(original.getCompanyId(), current.getCompanyId())
                || !Objects.equals(original.getEmployeeId(), current.getEmployeeId())
                || original.getRole() != current.getRole()
                || !accounts.isTokenCurrentlyValid(current.getId(), tokenVersion)) {
            throw unauthorized();
        }
        MapSqlParameterSource params = new MapSqlParameterSource("companyId", current.getCompanyId());
        String where = " where e.company_id = :companyId";
        if (current.getRole() == UserRole.MANAGER) {
            where += " and e.manager_id = :principalEmployeeId";
            params.addValue("principalEmployeeId", current.getEmployeeId());
        } else if (current.getRole() == UserRole.EMPLOYEE) {
            where += " and e.id = :principalEmployeeId";
            params.addValue("principalEmployeeId", current.getEmployeeId());
        } else if (current.getRole() != UserRole.COMPANY_ADMIN && current.getRole() != UserRole.HR) {
            throw unauthorized();
        }
        if (filters.containsKey("departmentId")) {
            UUID departmentId = UUID.fromString(filters.getFirst("departmentId"));
            params.addValue("departmentId", departmentId);
            String check = current.getRole() == UserRole.COMPANY_ADMIN || current.getRole() == UserRole.HR
                    ? "select count(*) from departments d where d.company_id = :companyId and d.id = :departmentId"
                    : "select count(*) from employees e" + where + " and e.department_id = :departmentId";
            Integer count = jdbc.queryForObject(check, params, Integer.class);
            if (count == null || count == 0) throw unauthorized();
            where += " and e.department_id = :departmentId";
        }
        if (filters.containsKey("employeeId")) {
            params.addValue("employeeId", UUID.fromString(filters.getFirst("employeeId")));
            where += " and e.id = :employeeId";
        }
        if (filters.containsKey("employmentStatus")) {
            params.addValue("employmentStatus", filters.getFirst("employmentStatus"));
            where += " and e.status = :employmentStatus";
        } else if (type == ExportReportType.UPCOMING) {
            where += " and e.status = 'ACTIVE'";
        }
        for (int start = 0; start < scope.size(); start += 1000) {
            List<UUID> batch = scope.subList(start, Math.min(start + 1000, scope.size()));
            params.addValue("ids", batch);
            Integer count = jdbc.queryForObject("select count(*) from employees e" + where + " and e.id in (:ids)",
                    params, Integer.class);
            if (count == null || count != batch.size()) throw unauthorized();
        }
        try {
            tokens.parse(token);
        } catch (JwtException | IllegalArgumentException exception) {
            throw unauthorized();
        }
    }

    private static ApiException unauthorized() {
        return new ApiException(HttpStatus.FORBIDDEN, "Export authorization is no longer valid");
    }
}
