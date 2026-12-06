package com.workmark.company.service;

import com.workmark.common.exception.ApiException;
import com.workmark.company.dto.PlatformCompanyDtos.CompanyAdmin;
import com.workmark.company.dto.PlatformCompanyDtos.CompanyDetails;
import com.workmark.company.dto.PlatformCompanyDtos.History;
import com.workmark.company.dto.PlatformCompanyDtos.Summary;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class PlatformCompanyDirectory {
    private static final Map<String, String> SORT_FIELDS = Map.of(
            "id", "c.id", "companyName", "c.company_name", "createdAt", "c.created_at",
            "status", "c.status", "timeZoneId", "c.time_zone_id");
    private static final String FROM = """
            FROM companies c
            LEFT JOIN LATERAL (
                SELECT id, display_name, email, active, activation_token_hash, activation_expires_at
                FROM user_accounts u
                WHERE u.company_id = c.id AND u.role = 'COMPANY_ADMIN'
                ORDER BY u.created_at, u.id LIMIT 1
            ) admin ON true
            """;
    private static final String SELECT = """
            SELECT c.id, c.company_name, c.email, c.phone, c.address, c.time_zone_id, c.status,
                   c.created_at, c.updated_at, admin.id AS admin_id, admin.display_name AS admin_name,
                   admin.email AS admin_email, admin.active AS admin_active,
                   admin.activation_token_hash IS NOT NULL AS admin_pending,
                   admin.activation_expires_at,
                   (SELECT count(*) FROM employees e WHERE e.company_id = c.id) AS employee_count
            """;
    private static final RowMapper<CompanyDetails> COMPANY = (rs, row) -> {
        UUID adminId = rs.getObject("admin_id", UUID.class);
        CompanyAdmin admin = null;
        if (adminId != null) {
            var expiry = rs.getTimestamp("activation_expires_at");
            String state = rs.getBoolean("admin_active") ? "ACTIVE"
                    : rs.getBoolean("admin_pending")
                    ? (expiry != null && expiry.toInstant().isAfter(java.time.Instant.now()) ? "PENDING" : "EXPIRED")
                    : "INACTIVE";
            admin = new CompanyAdmin(adminId, rs.getString("admin_name"), rs.getString("admin_email"), state);
        }
        return new CompanyDetails(rs.getObject("id", UUID.class), rs.getString("company_name"),
                rs.getString("email"), rs.getString("phone"), rs.getString("address"),
                rs.getString("time_zone_id"), externalStatus(rs.getString("status")),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant(),
                admin, rs.getLong("employee_count"));
    };
    private final JdbcTemplate jdbc;

    public PlatformCompanyDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public Page<CompanyDetails> list(String search, String status, Pageable pageable) {
        if (pageable.getPageNumber() < 0 || pageable.getPageSize() < 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid page or size");
        }
        String databaseStatus = switch (status == null ? "" : status) {
            case "" -> "";
            case "ACTIVE" -> "ACTIVE";
            case "SUSPENDED" -> "INACTIVE";
            case "ARCHIVED" -> "ARCHIVED";
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid company status");
        };
        String term = search == null ? "" : search.trim().toLowerCase(java.util.Locale.ROOT);
        if (term.length() > 254) throw new ApiException(HttpStatus.BAD_REQUEST, "Search is too long");
        String where = """
                WHERE (? = '' AND c.status <> 'ARCHIVED' OR c.status = ?)
                  AND (? = '' OR lower(c.company_name) LIKE ? OR CAST(c.id AS text) = ?
                       OR lower(admin.email) LIKE ?)
                """;
        StringBuilder order = new StringBuilder();
        pageable.getSort().forEach(item -> {
            String column = SORT_FIELDS.get(item.getProperty());
            if (column == null) throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid company sort field");
            if (!order.isEmpty()) order.append(", ");
            order.append(column).append(item.isAscending() ? " ASC" : " DESC");
        });
        if (order.isEmpty()) order.append("c.created_at DESC");
        if (pageable.getSort().getOrderFor("id") == null) order.append(", c.id ASC");
        Pageable bounded = PageRequest.of(pageable.getPageNumber(), Math.min(pageable.getPageSize(), 100),
                pageable.getSort());
        Object[] args = {databaseStatus, databaseStatus, term, "%" + term + "%", term, "%" + term + "%"};
        Long count = jdbc.queryForObject("SELECT count(*) " + FROM + where, Long.class, args);
        List<CompanyDetails> content = jdbc.query(SELECT + FROM + where + " ORDER BY " + order
                        + " LIMIT ? OFFSET ?", COMPANY, databaseStatus, databaseStatus, term, "%" + term + "%",
                term, "%" + term + "%", bounded.getPageSize(), bounded.getOffset());
        return new PageImpl<>(content, bounded, count == null ? 0 : count);
    }

    @Transactional(readOnly = true)
    public CompanyDetails get(UUID id) {
        return jdbc.query(SELECT + FROM + " WHERE c.id = ?", COMPANY, id).stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Company not found"));
    }

    @Transactional(readOnly = true)
    public Summary summary() {
        return jdbc.queryForObject("""
                SELECT count(*) AS total,
                       count(*) FILTER (WHERE c.status = 'ACTIVE') AS active,
                       count(*) FILTER (WHERE c.status = 'INACTIVE') AS suspended,
                       count(*) FILTER (WHERE c.status = 'ARCHIVED') AS archived,
                       count(*) FILTER (WHERE EXISTS (
                           SELECT 1 FROM user_accounts u WHERE u.company_id = c.id
                             AND u.role = 'COMPANY_ADMIN' AND NOT u.active
                             AND u.activation_token_hash IS NOT NULL)) AS pending
                FROM companies c
                """, (rs, row) -> new Summary(rs.getLong("total"), rs.getLong("active"),
                rs.getLong("suspended"), rs.getLong("archived"), rs.getLong("pending")));
    }

    @Transactional(readOnly = true)
    public List<History> history(UUID id) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM companies WHERE id=?)",
                Boolean.class, id))) throw new ApiException(HttpStatus.NOT_FOUND, "Company not found");
        return jdbc.query("""
                SELECT id, company_id, previous_status, new_status, actor_id, changed_at, reason
                FROM company_status_history WHERE company_id=? ORDER BY changed_at DESC, id DESC
                """, (rs, row) -> new History(rs.getObject("id", UUID.class),
                rs.getObject("company_id", UUID.class), externalStatus(rs.getString("previous_status")),
                externalStatus(rs.getString("new_status")), rs.getObject("actor_id", UUID.class),
                rs.getTimestamp("changed_at").toInstant(), rs.getString("reason")), id);
    }

    private static String externalStatus(String status) {
        return "INACTIVE".equals(status) ? "SUSPENDED" : status;
    }
}
