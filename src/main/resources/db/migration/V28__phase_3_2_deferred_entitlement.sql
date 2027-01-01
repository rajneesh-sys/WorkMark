CREATE TABLE leave_deferred_entitlements (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id),
    employee_id UUID NOT NULL,
    leave_type VARCHAR(20) NOT NULL CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED')),
    policy_version_id UUID NOT NULL,
    policy_year_start DATE NOT NULL,
    accrual_period_start DATE,
    accrual_period_end DATE,
    effective_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ,
    earned_amount NUMERIC(8,2) NOT NULL CHECK (earned_amount > 0),
    remaining_amount NUMERIC(8,2) NOT NULL CHECK (remaining_amount >= 0),
    released_amount NUMERIC(8,2) NOT NULL DEFAULT 0 CHECK (released_amount >= 0),
    expired_amount NUMERIC(8,2) NOT NULL DEFAULT 0 CHECK (expired_amount >= 0),
    state VARCHAR(24) NOT NULL DEFAULT 'AVAILABLE'
        CHECK (state IN ('AVAILABLE', 'PARTIALLY_RELEASED', 'RELEASED', 'EXPIRED', 'FORFEITED')),
    creation_operation_id UUID NOT NULL,
    carry_forward_policy BOOLEAN NOT NULL DEFAULT FALSE,
    carry_forward_remaining NUMERIC(8,2) NOT NULL DEFAULT 0 CHECK (carry_forward_remaining >= 0),
    carry_forward_expires_at TIMESTAMPTZ,
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_leave_deferred_tenant_id UNIQUE (id, company_id),
    CONSTRAINT uq_leave_deferred_creation_operation UNIQUE (creation_operation_id),
    CONSTRAINT fk_leave_deferred_employee_tenant
        FOREIGN KEY (employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_deferred_policy_tenant
        FOREIGN KEY (policy_version_id, company_id) REFERENCES leave_policy_versions(id, company_id),
    CONSTRAINT ck_leave_deferred_amounts
        CHECK (remaining_amount + released_amount + expired_amount = earned_amount),
    CONSTRAINT ck_leave_deferred_state_amounts
        CHECK ((state = 'RELEASED' AND remaining_amount = 0 AND released_amount = earned_amount)
            OR (state = 'EXPIRED' AND remaining_amount = 0 AND expired_amount > 0)
            OR (state = 'FORFEITED' AND remaining_amount = 0)
            OR (state IN ('AVAILABLE', 'PARTIALLY_RELEASED')))
);

CREATE INDEX idx_leave_deferred_release_order
    ON leave_deferred_entitlements(company_id, employee_id, leave_type, state,
                                    expires_at NULLS LAST, effective_at, id);
CREATE INDEX idx_leave_deferred_policy_period
    ON leave_deferred_entitlements(company_id, policy_version_id, policy_year_start);

ALTER TABLE leave_balance_entries
    ADD COLUMN deferred_entitlement_id UUID,
    ADD CONSTRAINT fk_leave_balance_entry_deferred_tenant
        FOREIGN KEY (deferred_entitlement_id, company_id)
        REFERENCES leave_deferred_entitlements(id, company_id);

CREATE TABLE leave_deferred_entitlement_events (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id),
    employee_id UUID NOT NULL,
    leave_type VARCHAR(20) NOT NULL CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED')),
    deferred_entitlement_id UUID NOT NULL,
    event_type VARCHAR(24) NOT NULL
        CHECK (event_type IN ('CREATED', 'RELEASED', 'EXPIRED', 'FORFEITED', 'CARRIED_FORWARD')),
    amount NUMERIC(8,2) NOT NULL CHECK (amount > 0),
    effective_at TIMESTAMPTZ NOT NULL,
    posting_operation_id UUID,
    policy_version_id UUID,
    policy_year_start DATE,
    accrual_period_start DATE,
    accrual_period_end DATE,
    reason VARCHAR(1000) NOT NULL CHECK (length(trim(reason)) > 0),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_leave_deferred_event_tenant_id UNIQUE (id, company_id),
    CONSTRAINT uq_leave_deferred_event_operation
        UNIQUE (deferred_entitlement_id, event_type, posting_operation_id),
    CONSTRAINT fk_leave_deferred_event_lot_tenant
        FOREIGN KEY (deferred_entitlement_id, company_id)
        REFERENCES leave_deferred_entitlements(id, company_id),
    CONSTRAINT fk_leave_deferred_event_employee_tenant
        FOREIGN KEY (employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_deferred_event_operation_tenant
        FOREIGN KEY (posting_operation_id, company_id)
        REFERENCES leave_balance_operations(id, company_id),
    CONSTRAINT fk_leave_deferred_event_policy_tenant
        FOREIGN KEY (policy_version_id, company_id)
        REFERENCES leave_policy_versions(id, company_id)
);

CREATE INDEX idx_leave_deferred_events_lot
    ON leave_deferred_entitlement_events(company_id, deferred_entitlement_id, effective_at, id);

CREATE TRIGGER trg_leave_deferred_entitlement_events_append_only
    BEFORE UPDATE OR DELETE ON leave_deferred_entitlement_events
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_audit_mutation();

CREATE TABLE leave_deferred_entitlement_operations (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id),
    employee_id UUID NOT NULL,
    leave_type VARCHAR(20) NOT NULL CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED')),
    deferred_entitlement_id UUID NOT NULL,
    operation_type VARCHAR(24) NOT NULL
        CHECK (operation_type IN ('CREATE', 'RELEASE', 'EXPIRY', 'FORFEIT', 'CARRY_FORWARD')),
    idempotency_key VARCHAR(200) NOT NULL,
    ledger_operation_id UUID,
    effective_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_leave_deferred_operation_key
        UNIQUE (company_id, employee_id, leave_type, idempotency_key),
    CONSTRAINT fk_leave_deferred_operation_lot_tenant
        FOREIGN KEY (deferred_entitlement_id, company_id)
        REFERENCES leave_deferred_entitlements(id, company_id),
    CONSTRAINT fk_leave_deferred_operation_employee_tenant
        FOREIGN KEY (employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_deferred_operation_ledger_tenant
        FOREIGN KEY (ledger_operation_id, company_id)
        REFERENCES leave_balance_operations(id, company_id)
);

CREATE TRIGGER trg_leave_deferred_operations_append_only
    BEFORE UPDATE OR DELETE ON leave_deferred_entitlement_operations
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_audit_mutation();

COMMENT ON TABLE leave_deferred_entitlements IS
    'Transactionally consistent deferred-earned state; never a separate available balance source.';
COMMENT ON TABLE leave_deferred_entitlement_events IS
    'Immutable audit trail of deferred creation, release, expiry, forfeiture and carry-forward.';
CREATE INDEX idx_employees_accrual_keyset ON employees(company_id, id);
