CREATE TABLE employee_imports (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id),
    actor_id UUID NOT NULL,
    actor_role VARCHAR(30) NOT NULL CHECK (actor_role IN ('COMPANY_ADMIN', 'HR')),
    file_name VARCHAR(255) NOT NULL,
    file_format VARCHAR(8) NOT NULL CHECK (file_format IN ('CSV', 'XLSX', 'XLS')),
    file_sha256 CHAR(64) NOT NULL,
    status VARCHAR(24) NOT NULL CHECK (status IN (
        'PENDING_CONFIRMATION', 'COMPLETED', 'REJECTED', 'FAILED', 'EXPIRED'
    )),
    import_mode VARCHAR(20) CHECK (import_mode IS NULL OR import_mode IN ('ALL_OR_NOTHING', 'VALID_ROWS_ONLY')),
    provision_accounts BOOLEAN NOT NULL DEFAULT FALSE,
    total_rows INTEGER NOT NULL CHECK (total_rows >= 0),
    valid_rows INTEGER NOT NULL CHECK (valid_rows >= 0),
    invalid_rows INTEGER NOT NULL CHECK (invalid_rows >= 0),
    duplicate_rows INTEGER NOT NULL CHECK (duplicate_rows >= 0),
    created_rows INTEGER CHECK (created_rows IS NULL OR created_rows >= 0),
    skipped_rows INTEGER CHECK (skipped_rows IS NULL OR skipped_rows >= 0),
    accounts_provisioned INTEGER CHECK (accounts_provisioned IS NULL OR accounts_provisioned >= 0),
    ignored_columns JSONB NOT NULL DEFAULT '[]'::jsonb,
    rows JSONB,
    failure_reason VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    confirmed_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    CONSTRAINT fk_employee_import_actor FOREIGN KEY (actor_id, company_id)
        REFERENCES user_accounts(id, company_id),
    CONSTRAINT ck_employee_import_counts CHECK (valid_rows + invalid_rows + duplicate_rows = total_rows)
);

CREATE INDEX idx_employee_imports_company_created ON employee_imports(company_id, created_at DESC);
CREATE INDEX idx_employee_imports_pending_expiry ON employee_imports(expires_at)
    WHERE status = 'PENDING_CONFIRMATION';
