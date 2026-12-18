package com.workmark.employee.importing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.workmark.auth.entity.UserRole;
import com.workmark.employee.dto.EmployeeImportDtos.ImportFileFormat;
import com.workmark.employee.dto.EmployeeImportDtos.ImportMode;
import com.workmark.employee.dto.EmployeeImportDtos.ImportRow;
import com.workmark.employee.dto.EmployeeImportDtos.ImportStatus;
import com.workmark.employee.dto.EmployeeImportDtos.ImportSummary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for staged imports and the import audit trail (one row per upload, tenant-scoped). */
@Repository
public class EmployeeImportRepository {
    private static final TypeReference<List<ImportRow>> ROWS = new TypeReference<>() {};
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};
    private static final String COLUMNS = """
            i.id, i.company_id, i.actor_id, i.actor_role, u.email as actor_email, i.file_name, i.file_format,
            i.file_sha256, i.status, i.import_mode, i.provision_accounts, i.total_rows, i.valid_rows,
            i.invalid_rows, i.duplicate_rows, i.created_rows, i.skipped_rows, i.accounts_provisioned,
            i.ignored_columns::text as ignored_columns, i.failure_reason, i.created_at, i.expires_at,
            i.confirmed_at, i.completed_at
            """;
    private static final String FROM = " from employee_imports i join user_accounts u on u.id = i.actor_id ";

    public record ImportRecord(UUID id, UUID companyId, UUID actorId, UserRole actorRole, String actorEmail,
                               String fileName, ImportFileFormat format, String sha256, ImportStatus status,
                               ImportMode mode, boolean provisionAccounts, ImportSummary summary,
                               List<String> ignoredColumns, List<ImportRow> rows, String failureReason,
                               Instant createdAt, Instant expiresAt, Instant confirmedAt, Instant completedAt) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public EmployeeImportRepository(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void insert(ImportRecord record) {
        jdbc.update("""
                insert into employee_imports(id, company_id, actor_id, actor_role, file_name, file_format,
                    file_sha256, status, import_mode, provision_accounts, total_rows, valid_rows, invalid_rows,
                    duplicate_rows, ignored_columns, rows, created_at, expires_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb), ?, ?)
                """, record.id(), record.companyId(), record.actorId(), record.actorRole().name(), record.fileName(),
                record.format().name(), record.sha256(), record.status().name(),
                record.mode() == null ? null : record.mode().name(), record.provisionAccounts(),
                record.summary().totalRows(), record.summary().validRows(), record.summary().invalidRows(),
                record.summary().duplicateRows(), write(record.ignoredColumns()), write(record.rows()),
                Timestamp.from(record.createdAt()), Timestamp.from(record.expiresAt()));
    }

    public Optional<ImportRecord> find(UUID id, UUID companyId, boolean includeRows) {
        String rows = includeRows ? ", i.rows::text as rows" : ", null as rows";
        return jdbc.query("select " + COLUMNS + rows + FROM + " where i.id = ? and i.company_id = ?",
                mapper(), id, companyId).stream().findFirst();
    }

    /** Locks the staged import for the rest of the transaction so concurrent confirmations are serialized. */
    public Optional<ImportRecord> lock(UUID id, UUID companyId) {
        List<UUID> locked = jdbc.queryForList(
                "select id from employee_imports where id = ? and company_id = ? for update", UUID.class,
                id, companyId);
        if (locked.isEmpty()) return Optional.empty();
        return find(id, companyId, true);
    }

    public List<ImportRecord> history(UUID companyId, int offset, int limit) {
        return jdbc.query("select " + COLUMNS + ", null as rows" + FROM
                + " where i.company_id = ? order by i.created_at desc, i.id desc offset ? limit ?",
                mapper(), companyId, offset, limit);
    }

    public long count(UUID companyId) {
        Long count = jdbc.queryForObject("select count(*) from employee_imports where company_id = ?",
                Long.class, companyId);
        return count == null ? 0 : count;
    }

    public void markConfirming(UUID id, UUID companyId, ImportMode mode, boolean provisionAccounts, Instant at) {
        int updated = jdbc.update("""
                update employee_imports set import_mode = ?, provision_accounts = ?, confirmed_at = ?
                where id = ? and company_id = ? and status = 'PENDING_CONFIRMATION'
                """, mode.name(), provisionAccounts, Timestamp.from(at), id, companyId);
        if (updated != 1) {
            throw new IllegalStateException("Employee import is no longer pending confirmation");
        }
    }

    public void complete(UUID id, UUID companyId, ImportStatus status, ImportSummary summary, List<ImportRow> rows,
                         String failureReason, Instant at) {
        int updated = jdbc.update("""
                update employee_imports
                set status = ?, created_rows = ?, skipped_rows = ?, accounts_provisioned = ?, rows = cast(? as jsonb),
                    failure_reason = ?, completed_at = ?
                where id = ? and company_id = ? and status = 'PENDING_CONFIRMATION'
                """, status.name(), summary.createdRows(), summary.skippedRows(), summary.accountsProvisioned(),
                write(rows), failureReason, Timestamp.from(at), id, companyId);
        if (updated != 1) {
            throw new IllegalStateException("Employee import is no longer pending confirmation");
        }
    }

    /** Records a terminal outcome without touching row detail; used after a rolled-back commit attempt. */
    public int fail(UUID id, UUID companyId, ImportStatus status, String failureReason, Instant at) {
        return jdbc.update("""
                update employee_imports
                set status = ?, rows = case when ? = 'EXPIRED' then null else rows end,
                    failure_reason = ?, completed_at = ?
                where id = ? and company_id = ? and status = 'PENDING_CONFIRMATION'
                    and ? in ('FAILED', 'REJECTED', 'EXPIRED')
                """, status.name(), status.name(), failureReason, Timestamp.from(at), id, companyId,
                status.name());
    }

    public int expirePending(Instant now) {
        return jdbc.update("""
                update employee_imports set status = 'EXPIRED', rows = null
                where status = 'PENDING_CONFIRMATION' and expires_at < ?
                """, Timestamp.from(now));
    }

    public int purgeRowDetail(Instant before) {
        return jdbc.update("update employee_imports set rows = null where rows is not null and created_at < ?",
                Timestamp.from(before));
    }

    private RowMapper<ImportRecord> mapper() {
        return (rs, rowNum) -> map(rs);
    }

    private ImportRecord map(ResultSet rs) throws SQLException {
        String mode = rs.getString("import_mode");
        ImportSummary summary = new ImportSummary(rs.getInt("total_rows"), rs.getInt("valid_rows"),
                rs.getInt("invalid_rows"), rs.getInt("duplicate_rows"), integer(rs, "created_rows"),
                integer(rs, "skipped_rows"), integer(rs, "accounts_provisioned"));
        String rows = rs.getString("rows");
        return new ImportRecord(rs.getObject("id", UUID.class), rs.getObject("company_id", UUID.class),
                rs.getObject("actor_id", UUID.class), UserRole.valueOf(rs.getString("actor_role")),
                rs.getString("actor_email"), rs.getString("file_name"),
                ImportFileFormat.valueOf(rs.getString("file_format")), rs.getString("file_sha256"),
                ImportStatus.valueOf(rs.getString("status")), mode == null ? null : ImportMode.valueOf(mode),
                rs.getBoolean("provision_accounts"), summary, read(rs.getString("ignored_columns"), STRINGS),
                rows == null ? null : read(rows, ROWS), rs.getString("failure_reason"),
                instant(rs, "created_at"), instant(rs, "expires_at"), instant(rs, "confirmed_at"),
                instant(rs, "completed_at"));
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }

    private String write(Object value) {
        try {
            return value == null ? null : json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to serialize import rows", exception);
        }
    }

    private <T> T read(String text, TypeReference<T> type) {
        try {
            return text == null ? null : json.readValue(text, type);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unable to deserialize import rows", exception);
        }
    }
}
