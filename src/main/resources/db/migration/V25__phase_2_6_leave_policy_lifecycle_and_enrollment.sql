ALTER TABLE leave_policy_versions
    ADD COLUMN excess_entitlement_treatment VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED'
        CHECK (excess_entitlement_treatment IN ('UNSPECIFIED', 'FORFEIT', 'DEFERRED')),
    ADD COLUMN forfeiture_approval_reference VARCHAR(1000),
    ADD COLUMN negative_balance_floor_days NUMERIC(8,2)
        CHECK (negative_balance_floor_days IS NULL OR negative_balance_floor_days < 0),
    ADD COLUMN negative_balance_recovery_terms VARCHAR(1000);

ALTER TABLE leave_policies
    ADD COLUMN negative_balance_floor_days NUMERIC(8,2)
        CHECK (negative_balance_floor_days IS NULL OR negative_balance_floor_days < 0),
    ADD COLUMN negative_balance_recovery_terms VARCHAR(1000);

CREATE TABLE leave_accrual_rollout_configuration (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    cutover_at TIMESTAMPTZ NOT NULL,
    automatic_allocation_enabled BOOLEAN NOT NULL DEFAULT FALSE
        CHECK (automatic_allocation_enabled = FALSE)
);

INSERT INTO leave_accrual_rollout_configuration (id, cutover_at, automatic_allocation_enabled)
VALUES (1, transaction_timestamp(), FALSE);

CREATE TABLE leave_accrual_eligibility (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL,
    employee_id UUID NOT NULL,
    leave_type VARCHAR(20) NOT NULL
        CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED')),
    status VARCHAR(24) NOT NULL
        CHECK (status IN ('PENDING', 'VERIFIED_NEW_HIRE', 'RECONCILED', 'EXCLUDED')),
    source VARCHAR(24) NOT NULL
        CHECK (source IN ('LEGACY_BACKFILL', 'VERIFIED_HIRE', 'BULK_IMPORT', 'REVIEW', 'INVALIDATION')),
    reason VARCHAR(1000) NOT NULL CHECK (length(trim(reason)) > 0),
    last_reviewed_by UUID,
    last_reviewed_at TIMESTAMPTZ,
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_leave_accrual_eligibility_employee_type
        UNIQUE (company_id, employee_id, leave_type),
    CONSTRAINT fk_leave_accrual_eligibility_employee_tenant
        FOREIGN KEY (employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_accrual_eligibility_reviewer_tenant
        FOREIGN KEY (last_reviewed_by, company_id) REFERENCES user_accounts(id, company_id),
    CONSTRAINT ck_leave_accrual_eligibility_review
        CHECK ((status IN ('RECONCILED', 'EXCLUDED') AND last_reviewed_by IS NOT NULL
                    AND last_reviewed_at IS NOT NULL)
            OR (status IN ('PENDING', 'VERIFIED_NEW_HIRE')
                    AND last_reviewed_by IS NULL AND last_reviewed_at IS NULL))
);

CREATE INDEX idx_leave_accrual_eligibility_pending
    ON leave_accrual_eligibility(company_id, status, employee_id, leave_type);

INSERT INTO leave_accrual_eligibility (
    id, company_id, employee_id, leave_type, status, source, reason,
    last_reviewed_by, last_reviewed_at, row_version, created_at, updated_at
)
SELECT gen_random_uuid(), employee.company_id, employee.id, paid.leave_type,
       'PENDING', 'LEGACY_BACKFILL',
       'Historical employee requires authorized reconciliation before automatic allocation',
       NULL, NULL, 0, transaction_timestamp(), transaction_timestamp()
FROM employees employee
CROSS JOIN (VALUES ('CASUAL'), ('SICK'), ('EARNED')) AS paid(leave_type);

CREATE TABLE leave_accrual_eligibility_events (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL,
    employee_id UUID NOT NULL,
    leave_type VARCHAR(20) NOT NULL
        CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED')),
    previous_status VARCHAR(24)
        CHECK (previous_status IS NULL OR previous_status IN ('PENDING', 'VERIFIED_NEW_HIRE', 'RECONCILED', 'EXCLUDED')),
    new_status VARCHAR(24) NOT NULL
        CHECK (new_status IN ('PENDING', 'VERIFIED_NEW_HIRE', 'RECONCILED', 'EXCLUDED')),
    source VARCHAR(24) NOT NULL
        CHECK (source IN ('LEGACY_BACKFILL', 'VERIFIED_HIRE', 'BULK_IMPORT', 'REVIEW', 'INVALIDATION')),
    actor_id UUID,
    reason VARCHAR(1000) NOT NULL CHECK (length(trim(reason)) > 0),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_leave_accrual_eligibility_event_employee_tenant
        FOREIGN KEY (employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_accrual_eligibility_event_actor_tenant
        FOREIGN KEY (actor_id, company_id) REFERENCES user_accounts(id, company_id)
);

CREATE INDEX idx_leave_accrual_eligibility_events_employee
    ON leave_accrual_eligibility_events(company_id, employee_id, leave_type, created_at);

CREATE TRIGGER trg_leave_accrual_eligibility_events_immutable
    BEFORE UPDATE OR DELETE ON leave_accrual_eligibility_events
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_audit_mutation();

INSERT INTO leave_accrual_eligibility_events (
    id, company_id, employee_id, leave_type, previous_status, new_status, source,
    actor_id, reason, created_at, updated_at
)
SELECT gen_random_uuid(), employee.company_id, employee.id, paid.leave_type,
       NULL, 'PENDING', 'LEGACY_BACKFILL', NULL,
       'Historical employee requires authorized reconciliation before automatic allocation',
       transaction_timestamp(), transaction_timestamp()
FROM employees employee
CROSS JOIN (VALUES ('CASUAL'), ('SICK'), ('EARNED')) AS paid(leave_type);

CREATE TABLE leave_entitlement_reconciliation_cases (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL,
    employee_id UUID NOT NULL,
    leave_type VARCHAR(20) NOT NULL
        CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED')),
    assessment_fingerprint VARCHAR(64) NOT NULL,
    evidence_reference VARCHAR(1000) NOT NULL CHECK (length(trim(evidence_reference)) > 0),
    request_reason VARCHAR(1000) NOT NULL CHECK (length(trim(request_reason)) > 0),
    requested_by UUID NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING_REVIEW'
        CHECK (status IN ('PENDING_REVIEW', 'APPROVED', 'STALE', 'REJECTED')),
    reviewed_by UUID,
    reviewed_at TIMESTAMPTZ,
    review_reason VARCHAR(1000),
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_leave_reconciliation_case_employee_tenant
        FOREIGN KEY (employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_reconciliation_case_requester_tenant
        FOREIGN KEY (requested_by, company_id) REFERENCES user_accounts(id, company_id),
    CONSTRAINT fk_leave_reconciliation_case_reviewer_tenant
        FOREIGN KEY (reviewed_by, company_id) REFERENCES user_accounts(id, company_id),
    CONSTRAINT ck_leave_reconciliation_case_review
        CHECK ((status = 'PENDING_REVIEW' AND reviewed_by IS NULL AND reviewed_at IS NULL)
            OR (status <> 'PENDING_REVIEW' AND reviewed_by IS NOT NULL AND reviewed_at IS NOT NULL))
);

CREATE UNIQUE INDEX uq_leave_reconciliation_case_pending
    ON leave_entitlement_reconciliation_cases(company_id, employee_id, leave_type)
    WHERE status = 'PENDING_REVIEW';

CREATE INDEX idx_leave_reconciliation_cases_tenant_status
    ON leave_entitlement_reconciliation_cases(company_id, status, requested_at);

CREATE FUNCTION prevent_leave_reconciliation_case_mutation() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'UPDATE'
       AND OLD.status = 'PENDING_REVIEW'
       AND NEW.status IN ('APPROVED', 'STALE', 'REJECTED')
       AND (to_jsonb(OLD) - 'status' - 'reviewed_by' - 'reviewed_at'
            - 'review_reason' - 'updated_at' - 'row_version')
           = (to_jsonb(NEW) - 'status' - 'reviewed_by' - 'reviewed_at'
              - 'review_reason' - 'updated_at' - 'row_version')
       AND NEW.reviewed_by IS NOT NULL
       AND NEW.reviewed_at IS NOT NULL THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'leave reconciliation cases are immutable except for one review transition';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_reconciliation_cases_immutable
    BEFORE UPDATE OR DELETE ON leave_entitlement_reconciliation_cases
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_reconciliation_case_mutation();

CREATE OR REPLACE FUNCTION prevent_leave_policy_version_mutation() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'UPDATE'
       AND OLD.effective_to IS NULL
       AND NEW.effective_to IS NOT NULL
       AND OLD.eligibility_finalized = TRUE
       AND NEW.eligibility_finalized = TRUE
       AND (to_jsonb(OLD) - 'effective_to' - 'updated_at')
           = (to_jsonb(NEW) - 'effective_to' - 'updated_at') THEN
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE'
       AND OLD.eligibility_finalized = FALSE
       AND NEW.eligibility_finalized = TRUE
       AND (to_jsonb(OLD) - 'eligibility_finalized' - 'updated_at')
           = (to_jsonb(NEW) - 'eligibility_finalized' - 'updated_at') THEN
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE'
       AND OLD.active = FALSE
       AND NEW.active = TRUE
       AND OLD.eligibility_finalized = TRUE
       AND NEW.eligibility_finalized = TRUE
       AND (to_jsonb(OLD) - 'active' - 'updated_at')
           = (to_jsonb(NEW) - 'active' - 'updated_at') THEN
        RETURN NEW;
    END IF;
    IF TG_OP = 'UPDATE'
       AND OLD.automatic_allocation_enabled = FALSE
       AND NEW.automatic_allocation_enabled = TRUE
       AND OLD.eligibility_finalized = TRUE
       AND NEW.eligibility_finalized = TRUE
       AND OLD.active = TRUE
       AND NEW.active = TRUE
       AND NEW.leave_type <> 'UNPAID'
       AND (NEW.maximum_balance_days IS NULL
            OR (NEW.excess_entitlement_treatment = 'FORFEIT'
                AND length(trim(coalesce(NEW.forfeiture_approval_reference, ''))) > 0))
       AND (NOT NEW.allow_negative_balance
            OR (NEW.negative_balance_floor_days < 0
                AND length(trim(coalesce(NEW.negative_balance_recovery_terms, ''))) > 0))
       AND (to_jsonb(OLD) - 'automatic_allocation_enabled' - 'updated_at')
           = (to_jsonb(NEW) - 'automatic_allocation_enabled' - 'updated_at') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'leave policy versions are immutable except for guarded lifecycle transitions';
END;
$$ LANGUAGE plpgsql;

COMMENT ON TABLE leave_accrual_eligibility IS
    'Explicit employee/type write gate. Existing employees are backfilled PENDING; account state is not eligibility.';
COMMENT ON TABLE leave_accrual_eligibility_events IS
    'Immutable audit trail for leave accrual eligibility and reconciliation gate transitions.';
COMMENT ON TABLE leave_entitlement_reconciliation_cases IS
    'Stale-state checked, no-adjustment review workflow; this table does not apply ledger adjustments.';
