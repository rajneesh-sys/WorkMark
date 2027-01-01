-- Phase 3: automatic leave accrual scheduler coordination, tenant controls and operational audit.
-- Additive only. No ledger, policy or eligibility rows are modified. Automatic allocation stays
-- disabled: the V25 rollout gate is untouched and every tenant defaults to no control row (DISABLED).

CREATE TABLE leave_accrual_tenant_controls (
    company_id UUID PRIMARY KEY REFERENCES companies(id),
    processing_mode VARCHAR(16) NOT NULL
        CHECK (processing_mode IN ('DISABLED', 'DRY_RUN', 'EXECUTE')),
    reason VARCHAR(1000) NOT NULL CHECK (length(trim(reason)) > 0),
    authorized_by UUID,
    platform_authorized_by UUID,
    effective_at TIMESTAMPTZ NOT NULL,
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_leave_accrual_tenant_control_actor_tenant
        FOREIGN KEY (authorized_by, company_id) REFERENCES user_accounts(id, company_id),
    CONSTRAINT fk_leave_accrual_tenant_control_platform_actor
        FOREIGN KEY (platform_authorized_by) REFERENCES user_accounts(id),
    CONSTRAINT ck_leave_accrual_tenant_control_actor
        CHECK ((authorized_by IS NOT NULL) <> (platform_authorized_by IS NOT NULL))
);

CREATE TABLE leave_accrual_tenant_control_events (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id),
    previous_mode VARCHAR(16)
        CHECK (previous_mode IS NULL OR previous_mode IN ('DISABLED', 'DRY_RUN', 'EXECUTE')),
    new_mode VARCHAR(16) NOT NULL
        CHECK (new_mode IN ('DISABLED', 'DRY_RUN', 'EXECUTE')),
    actor_id UUID,
    platform_actor_id UUID,
    reason VARCHAR(1000) NOT NULL CHECK (length(trim(reason)) > 0),
    effective_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_leave_accrual_tenant_control_event_actor_tenant
        FOREIGN KEY (actor_id, company_id) REFERENCES user_accounts(id, company_id),
    CONSTRAINT fk_leave_accrual_tenant_control_event_platform_actor
        FOREIGN KEY (platform_actor_id) REFERENCES user_accounts(id),
    CONSTRAINT ck_leave_accrual_tenant_control_event_actor
        CHECK (actor_id IS NULL OR platform_actor_id IS NULL)
);

CREATE INDEX idx_leave_accrual_tenant_control_events_company
    ON leave_accrual_tenant_control_events(company_id, created_at DESC);

CREATE TRIGGER trg_leave_accrual_tenant_control_events_immutable
    BEFORE UPDATE OR DELETE ON leave_accrual_tenant_control_events
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_audit_mutation();

CREATE TABLE leave_accrual_scheduler_runs (
    id UUID PRIMARY KEY,
    processing_mode VARCHAR(16) NOT NULL CHECK (processing_mode IN ('DRY_RUN', 'EXECUTE')),
    node_id VARCHAR(100) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED')),
    started_at TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ,
    tenants_claimed INTEGER NOT NULL DEFAULT 0 CHECK (tenants_claimed >= 0),
    tenants_failed INTEGER NOT NULL DEFAULT 0 CHECK (tenants_failed >= 0),
    employees_evaluated INTEGER NOT NULL DEFAULT 0 CHECK (employees_evaluated >= 0),
    eligible_employees INTEGER NOT NULL DEFAULT 0 CHECK (eligible_employees >= 0),
    skipped_employees INTEGER NOT NULL DEFAULT 0 CHECK (skipped_employees >= 0),
    pending_reconciliation INTEGER NOT NULL DEFAULT 0 CHECK (pending_reconciliation >= 0),
    due_periods_discovered INTEGER NOT NULL DEFAULT 0 CHECK (due_periods_discovered >= 0),
    catch_up_periods INTEGER NOT NULL DEFAULT 0 CHECK (catch_up_periods >= 0),
    proposed_credits INTEGER NOT NULL DEFAULT 0 CHECK (proposed_credits >= 0),
    posted_operations INTEGER NOT NULL DEFAULT 0 CHECK (posted_operations >= 0),
    duplicates_prevented INTEGER NOT NULL DEFAULT 0 CHECK (duplicates_prevented >= 0),
    flagged_items INTEGER NOT NULL DEFAULT 0 CHECK (flagged_items >= 0),
    failed_items INTEGER NOT NULL DEFAULT 0 CHECK (failed_items >= 0),
    retry_attempts INTEGER NOT NULL DEFAULT 0 CHECK (retry_attempts >= 0),
    unsupported_policies INTEGER NOT NULL DEFAULT 0 CHECK (unsupported_policies >= 0),
    backlog_tenants INTEGER NOT NULL DEFAULT 0 CHECK (backlog_tenants >= 0),
    failure_summary VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_leave_accrual_run_finished
        CHECK ((status = 'RUNNING' AND finished_at IS NULL)
            OR (status <> 'RUNNING' AND finished_at IS NOT NULL AND finished_at >= started_at))
);

CREATE INDEX idx_leave_accrual_scheduler_runs_started
    ON leave_accrual_scheduler_runs(started_at DESC);

CREATE TABLE leave_accrual_tenant_claims (
    company_id UUID PRIMARY KEY REFERENCES companies(id),
    lease_run_id UUID REFERENCES leave_accrual_scheduler_runs(id),
    lease_expires_at TIMESTAMPTZ,
    dry_run_cursor_employee_id UUID,
    execute_cursor_employee_id UUID,
    last_run_started_at TIMESTAMPTZ,
    last_pass_completed_at TIMESTAMPTZ,
    next_eligible_at TIMESTAMPTZ,
    consecutive_failures INTEGER NOT NULL DEFAULT 0 CHECK (consecutive_failures >= 0),
    halted BOOLEAN NOT NULL DEFAULT FALSE,
    last_failure_class VARCHAR(40),
    last_failure_detail VARCHAR(1000),
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_leave_accrual_claim_dry_run_cursor_tenant
        FOREIGN KEY (dry_run_cursor_employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_accrual_claim_execute_cursor_tenant
        FOREIGN KEY (execute_cursor_employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT ck_leave_accrual_claim_lease
        CHECK ((lease_run_id IS NULL AND lease_expires_at IS NULL)
            OR (lease_run_id IS NOT NULL AND lease_expires_at IS NOT NULL))
);

CREATE INDEX idx_leave_accrual_tenant_claims_schedule
    ON leave_accrual_tenant_claims(halted, next_eligible_at, last_run_started_at);

CREATE TABLE leave_accrual_run_items (
    id UUID PRIMARY KEY,
    run_id UUID NOT NULL REFERENCES leave_accrual_scheduler_runs(id),
    company_id UUID NOT NULL REFERENCES companies(id),
    employee_id UUID,
    leave_type VARCHAR(20)
        CHECK (leave_type IS NULL OR leave_type IN ('CASUAL', 'SICK', 'EARNED')),
    policy_version_id UUID,
    policy_year_start DATE,
    accrual_period_start DATE,
    accrual_period_end DATE,
    effective_date DATE,
    processing_mode VARCHAR(16) NOT NULL CHECK (processing_mode IN ('DRY_RUN', 'EXECUTE')),
    event_type VARCHAR(24) NOT NULL CHECK (event_type IN (
        'INITIAL_ALLOCATION', 'PERIODIC_ACCRUAL', 'CARRY_FORWARD', 'EXPIRY', 'EMPLOYEE', 'TENANT'
    )),
    outcome VARCHAR(24) NOT NULL CHECK (outcome IN (
        'PROPOSED', 'POSTED', 'DUPLICATE_PREVENTED', 'SKIPPED', 'FLAGGED', 'FAILED', 'RETRY_SCHEDULED'
    )),
    reason_code VARCHAR(64),
    detail VARCHAR(1000),
    proposed_delta_days NUMERIC(8,2),
    posted_delta_days NUMERIC(8,2),
    capped_days NUMERIC(8,2) CHECK (capped_days IS NULL OR capped_days >= 0),
    ledger_operation_id UUID,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_leave_accrual_item_employee_tenant
        FOREIGN KEY (employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_accrual_item_policy_tenant
        FOREIGN KEY (policy_version_id, company_id) REFERENCES leave_policy_versions(id, company_id),
    CONSTRAINT fk_leave_accrual_item_operation_tenant
        FOREIGN KEY (ledger_operation_id, company_id) REFERENCES leave_balance_operations(id, company_id),
    CONSTRAINT ck_leave_accrual_item_period
        CHECK ((accrual_period_start IS NULL AND accrual_period_end IS NULL)
            OR (accrual_period_start IS NOT NULL AND accrual_period_end >= accrual_period_start)),
    CONSTRAINT ck_leave_accrual_item_posted
        CHECK ((outcome = 'POSTED' AND processing_mode = 'EXECUTE' AND ledger_operation_id IS NOT NULL)
            OR (outcome = 'DUPLICATE_PREVENTED')
            OR (outcome NOT IN ('POSTED', 'DUPLICATE_PREVENTED') AND ledger_operation_id IS NULL)),
    CONSTRAINT ck_leave_accrual_item_dry_run_never_posts
        CHECK (processing_mode <> 'DRY_RUN' OR (outcome <> 'POSTED' AND posted_delta_days IS NULL))
);

CREATE INDEX idx_leave_accrual_run_items_run ON leave_accrual_run_items(run_id);
CREATE INDEX idx_leave_accrual_run_items_tenant_outcome
    ON leave_accrual_run_items(company_id, outcome, created_at DESC);
CREATE INDEX idx_leave_accrual_run_items_employee
    ON leave_accrual_run_items(company_id, employee_id, leave_type, created_at DESC);
CREATE INDEX idx_leave_accrual_run_items_retention ON leave_accrual_run_items(created_at);
CREATE UNIQUE INDEX uq_leave_accrual_run_item_posted_operation
    ON leave_accrual_run_items(ledger_operation_id) WHERE outcome = 'POSTED';

CREATE FUNCTION prevent_leave_accrual_run_item_update() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'DELETE'
       AND current_setting('workmark.run_item_retention_purge', true) = 'on' THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'leave accrual run items are append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_accrual_run_items_append_only
    BEFORE UPDATE OR DELETE ON leave_accrual_run_items
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_accrual_run_item_update();

CREATE FUNCTION validate_leave_accrual_run_item_operation() RETURNS trigger AS $$
DECLARE
    operation_employee UUID;
    operation_leave_type VARCHAR(20);
BEGIN
    IF NEW.ledger_operation_id IS NULL THEN
        RETURN NEW;
    END IF;
    SELECT employee_id, leave_type INTO operation_employee, operation_leave_type
      FROM leave_balance_operations
     WHERE id = NEW.ledger_operation_id AND company_id = NEW.company_id;
    IF operation_employee IS NULL OR operation_employee <> NEW.employee_id
       OR operation_leave_type <> NEW.leave_type THEN
        RAISE EXCEPTION 'leave accrual run item does not match its ledger operation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_accrual_run_items_operation_validate
    BEFORE INSERT ON leave_accrual_run_items
    FOR EACH ROW EXECUTE FUNCTION validate_leave_accrual_run_item_operation();

CREATE FUNCTION purge_expired_leave_accrual_run_items(p_cutoff TIMESTAMPTZ, p_batch INTEGER)
RETURNS INTEGER AS $$
DECLARE
    purged INTEGER;
BEGIN
    IF p_cutoff IS NULL OR p_batch IS NULL OR p_batch < 1 OR p_batch > 10000 THEN
        RAISE EXCEPTION 'invalid leave accrual run-item retention parameters';
    END IF;
    PERFORM set_config('workmark.run_item_retention_purge', 'on', true);
    WITH candidates AS (
        SELECT id
        FROM leave_accrual_run_items
        WHERE created_at < p_cutoff
        ORDER BY created_at, id
        LIMIT p_batch
    )
    DELETE FROM leave_accrual_run_items item
    USING candidates
    WHERE item.id = candidates.id;
    GET DIAGNOSTICS purged = ROW_COUNT;
    PERFORM set_config('workmark.run_item_retention_purge', 'off', true);
    RETURN purged;
END;
$$ LANGUAGE plpgsql;

COMMENT ON TABLE leave_accrual_tenant_controls IS
    'Fail-closed per-tenant scheduler mode; a missing row means DISABLED. EXECUTE additionally requires the V25 rollout gate.';
COMMENT ON TABLE leave_accrual_tenant_control_events IS
    'Immutable audit trail of tenant scheduler control changes.';
COMMENT ON TABLE leave_accrual_scheduler_runs IS
    'One row per scheduler tick on any replica; counters are low-cardinality operational evidence.';
COMMENT ON TABLE leave_accrual_tenant_claims IS
    'Short-lived tenant leases, scan cursors and bounded retry state. Period completion is derived from ledger operations, never from this table.';
COMMENT ON TABLE leave_accrual_run_items IS
    'Append-only per-item outcomes including dry-run proposals; POSTED rows always reference the ledger operation written in the same transaction.';
