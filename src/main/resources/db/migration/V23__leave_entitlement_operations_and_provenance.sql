CREATE TABLE leave_balance_operations (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id),
    employee_id UUID NOT NULL,
    leave_type VARCHAR(20) NOT NULL CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED', 'UNPAID')),
    operation_type VARCHAR(32) NOT NULL CHECK (operation_type IN (
        'INITIAL_ALLOCATION', 'PERIODIC_ACCRUAL', 'POLICY_ADJUSTMENT',
        'ELIGIBILITY_ADJUSTMENT', 'MANUAL_ADJUSTMENT', 'CARRY_FORWARD',
        'EXPIRY', 'REVERSAL', 'CONSUMPTION', 'RESTORATION'
    )),
    idempotency_key VARCHAR(200) NOT NULL,
    policy_version_id UUID,
    policy_year_start DATE,
    accrual_period_start DATE,
    accrual_period_end DATE,
    entitlement_delta_days NUMERIC(8,2) NOT NULL DEFAULT 0 CHECK (entitlement_delta_days >= 0),
    requested_delta_days NUMERIC(8,2) NOT NULL CHECK (requested_delta_days <> 0),
    posted_delta_days NUMERIC(8,2) NOT NULL DEFAULT 0,
    related_entry_id UUID,
    actor_id UUID,
    reason VARCHAR(1000) NOT NULL CHECK (length(trim(reason)) > 0),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_leave_balance_operation_key
        UNIQUE (company_id, employee_id, leave_type, idempotency_key),
    CONSTRAINT uq_leave_balance_operation_tenant_id UNIQUE (id, company_id),
    CONSTRAINT fk_leave_balance_operation_employee_tenant
        FOREIGN KEY (employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_balance_operation_policy_tenant
        FOREIGN KEY (policy_version_id, company_id)
        REFERENCES leave_policy_versions(id, company_id),
    CONSTRAINT fk_leave_balance_operation_actor_tenant
        FOREIGN KEY (actor_id, company_id) REFERENCES user_accounts(id, company_id),
    CONSTRAINT ck_leave_balance_operation_period
        CHECK ((accrual_period_start IS NULL AND accrual_period_end IS NULL)
            OR (accrual_period_start IS NOT NULL AND accrual_period_end >= accrual_period_start)),
    CONSTRAINT ck_leave_balance_operation_posted_sign
        CHECK (posted_delta_days = 0
            OR sign(posted_delta_days) = sign(requested_delta_days)),
    CONSTRAINT ck_leave_balance_operation_posted_limit
        CHECK (abs(posted_delta_days) <= abs(requested_delta_days)),
    CONSTRAINT ck_leave_balance_operation_paid_leave_only CHECK (leave_type <> 'UNPAID')
);

CREATE INDEX idx_leave_balance_operations_policy_period
    ON leave_balance_operations(company_id, employee_id, leave_type, policy_version_id,
                                accrual_period_start, accrual_period_end);

ALTER TABLE leave_balance_entries
    ADD COLUMN operation_id UUID,
    ADD COLUMN policy_version_id UUID,
    ADD COLUMN policy_year_start DATE,
    ADD COLUMN accrual_period_start DATE,
    ADD COLUMN accrual_period_end DATE,
    ADD COLUMN related_entry_id UUID,
    ADD CONSTRAINT uq_leave_balance_entry_tenant_id UNIQUE (id, company_id),
    ADD CONSTRAINT fk_leave_balance_entry_operation_tenant
        FOREIGN KEY (operation_id, company_id)
        REFERENCES leave_balance_operations(id, company_id),
    ADD CONSTRAINT fk_leave_balance_entry_policy_tenant
        FOREIGN KEY (policy_version_id, company_id)
        REFERENCES leave_policy_versions(id, company_id),
    ADD CONSTRAINT fk_leave_balance_entry_related_tenant
        FOREIGN KEY (related_entry_id, company_id)
        REFERENCES leave_balance_entries(id, company_id),
    ADD CONSTRAINT ck_leave_balance_entry_period
        CHECK ((accrual_period_start IS NULL AND accrual_period_end IS NULL)
            OR (accrual_period_start IS NOT NULL AND accrual_period_end >= accrual_period_start));

ALTER TABLE leave_balance_entries
    DROP CONSTRAINT leave_balance_entries_transaction_type_check,
    ADD CONSTRAINT ck_leave_balance_transaction_type CHECK (transaction_type IN (
        'ALLOCATION', 'ACCRUAL', 'CONSUMPTION', 'RESTORATION',
        'MANUAL_ADJUSTMENT', 'CARRY_FORWARD', 'EXPIRY',
        'POLICY_ADJUSTMENT', 'ELIGIBILITY_ADJUSTMENT', 'REVERSAL'
    )),
    DROP CONSTRAINT ck_leave_balance_entry_sign,
    ADD CONSTRAINT ck_leave_balance_entry_sign CHECK (
        (transaction_type IN ('ALLOCATION', 'ACCRUAL', 'RESTORATION', 'CARRY_FORWARD')
            AND delta_days > 0)
        OR (transaction_type IN ('CONSUMPTION', 'EXPIRY') AND delta_days < 0)
        OR (transaction_type IN (
            'MANUAL_ADJUSTMENT', 'POLICY_ADJUSTMENT', 'ELIGIBILITY_ADJUSTMENT', 'REVERSAL'
        ) AND delta_days <> 0)
    );

CREATE UNIQUE INDEX uq_leave_balance_entry_operation
    ON leave_balance_entries(operation_id)
    WHERE operation_id IS NOT NULL;
ALTER TABLE leave_balance_operations
    ADD CONSTRAINT fk_leave_balance_operation_related_entry
        FOREIGN KEY (related_entry_id, company_id)
        REFERENCES leave_balance_entries(id, company_id);
CREATE INDEX idx_leave_balance_entries_policy_period
    ON leave_balance_entries(company_id, employee_id, policy_version_id,
                             accrual_period_start, accrual_period_end);
CREATE INDEX idx_leave_balance_entries_related
    ON leave_balance_entries(company_id, related_entry_id)
    WHERE related_entry_id IS NOT NULL;

CREATE TABLE leave_balance_entry_allocations (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL,
    employee_id UUID NOT NULL,
    leave_type VARCHAR(20) NOT NULL CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED', 'UNPAID')),
    source_entry_id UUID NOT NULL,
    application_entry_id UUID NOT NULL,
    application_type VARCHAR(20) NOT NULL CHECK (application_type IN (
        'CONSUMPTION', 'RESTORATION', 'EXPIRY', 'DEBT_OFFSET', 'REVERSAL'
    )),
    amount_days NUMERIC(8,2) NOT NULL CHECK (amount_days > 0),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_leave_balance_entry_allocation
        UNIQUE (source_entry_id, application_entry_id, application_type),
    CONSTRAINT fk_leave_balance_allocation_source_tenant
        FOREIGN KEY (source_entry_id, company_id)
        REFERENCES leave_balance_entries(id, company_id),
    CONSTRAINT fk_leave_balance_allocation_application_tenant
        FOREIGN KEY (application_entry_id, company_id)
        REFERENCES leave_balance_entries(id, company_id),
    CONSTRAINT fk_leave_balance_allocation_employee_tenant
        FOREIGN KEY (employee_id, company_id)
        REFERENCES employees(id, company_id)
);

CREATE INDEX idx_leave_balance_allocations_source
    ON leave_balance_entry_allocations(company_id, source_entry_id, application_type);
CREATE INDEX idx_leave_balance_allocations_application
    ON leave_balance_entry_allocations(company_id, application_entry_id);

CREATE FUNCTION validate_leave_balance_entry_allocation() RETURNS trigger AS $$
DECLARE
    source_employee UUID;
    source_leave_type VARCHAR(20);
    source_delta NUMERIC(8,2);
    application_employee UUID;
    application_leave_type VARCHAR(20);
    application_transaction_type VARCHAR(24);
    application_delta NUMERIC(8,2);
    consumed NUMERIC(8,2);
    restored NUMERIC(8,2);
BEGIN
    SELECT employee_id, leave_type, delta_days
      INTO source_employee, source_leave_type, source_delta
      FROM leave_balance_entries
     WHERE id = NEW.source_entry_id AND company_id = NEW.company_id;
    SELECT employee_id, leave_type, transaction_type, delta_days
      INTO application_employee, application_leave_type, application_transaction_type, application_delta
      FROM leave_balance_entries
     WHERE id = NEW.application_entry_id AND company_id = NEW.company_id;

    IF source_employee IS NULL OR application_employee IS NULL
       OR source_employee <> NEW.employee_id OR application_employee <> NEW.employee_id
       OR source_leave_type <> NEW.leave_type OR application_leave_type <> NEW.leave_type THEN
        RAISE EXCEPTION 'leave balance allocation must reference entries for the same employee and leave type';
    END IF;

    IF source_delta <= 0 THEN
        RAISE EXCEPTION 'leave balance allocation source must be a positive credit entry';
    END IF;

    IF NEW.application_type IN ('CONSUMPTION', 'EXPIRY', 'DEBT_OFFSET', 'REVERSAL')
       AND application_delta >= 0 THEN
        RAISE EXCEPTION 'leave balance debit allocation must reference a negative ledger entry';
    END IF;
    IF NEW.application_type = 'RESTORATION' AND application_delta <= 0 THEN
        RAISE EXCEPTION 'leave balance restoration allocation must reference a positive ledger entry';
    END IF;
    IF NEW.application_type = 'CONSUMPTION' AND application_transaction_type <> 'CONSUMPTION' THEN
        RAISE EXCEPTION 'consumption allocation must reference a consumption ledger entry';
    END IF;
    IF NEW.application_type = 'EXPIRY' AND application_transaction_type <> 'EXPIRY' THEN
        RAISE EXCEPTION 'expiry allocation must reference an expiry ledger entry';
    END IF;
    IF NEW.application_type = 'RESTORATION'
       AND application_transaction_type NOT IN ('RESTORATION', 'REVERSAL') THEN
        RAISE EXCEPTION 'restoration allocation must reference a restoration or reversal ledger entry';
    END IF;

    SELECT coalesce(sum(amount_days), 0) INTO consumed
      FROM leave_balance_entry_allocations
     WHERE source_entry_id = NEW.source_entry_id
       AND application_type IN ('CONSUMPTION', 'EXPIRY', 'DEBT_OFFSET', 'REVERSAL');
    SELECT coalesce(sum(amount_days), 0) INTO restored
      FROM leave_balance_entry_allocations
     WHERE source_entry_id = NEW.source_entry_id
       AND application_type = 'RESTORATION';

    IF NEW.application_type = 'RESTORATION' THEN
        IF restored + NEW.amount_days > consumed THEN
            RAISE EXCEPTION 'restoration cannot exceed previously applied leave';
        END IF;
    ELSIF consumed - restored + NEW.amount_days > source_delta THEN
        RAISE EXCEPTION 'leave balance source lot would be over-applied';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_balance_entry_allocation_validate
    BEFORE INSERT ON leave_balance_entry_allocations
    FOR EACH ROW EXECUTE FUNCTION validate_leave_balance_entry_allocation();

CREATE FUNCTION prevent_leave_balance_entry_allocation_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'leave balance allocation history is immutable';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_balance_entry_allocation_immutable
    BEFORE UPDATE OR DELETE ON leave_balance_entry_allocations
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_balance_entry_allocation_mutation();

CREATE FUNCTION prevent_leave_balance_operation_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'leave balance operation history is immutable';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_balance_operations_immutable
    BEFORE UPDATE OR DELETE ON leave_balance_operations
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_balance_operation_mutation();

CREATE FUNCTION validate_leave_balance_operation_entry() RETURNS trigger AS $$
DECLARE
    operation_company UUID;
    operation_employee UUID;
    operation_leave_type VARCHAR(20);
    operation_kind VARCHAR(32);
    operation_policy_version UUID;
    operation_policy_year_start DATE;
    operation_period_start DATE;
    operation_period_end DATE;
    operation_posted_delta NUMERIC(8,2);
BEGIN
    IF NEW.operation_id IS NULL THEN
        RETURN NEW;
    END IF;
    SELECT company_id, employee_id, leave_type, operation_type, policy_version_id,
           policy_year_start, accrual_period_start, accrual_period_end, posted_delta_days
      INTO operation_company, operation_employee, operation_leave_type, operation_kind,
           operation_policy_version, operation_policy_year_start, operation_period_start,
           operation_period_end, operation_posted_delta
      FROM leave_balance_operations
     WHERE id = NEW.operation_id;
    IF operation_company IS NULL OR operation_company <> NEW.company_id
       OR operation_employee <> NEW.employee_id OR operation_leave_type <> NEW.leave_type
       OR operation_posted_delta <> NEW.delta_days
       OR operation_policy_version IS DISTINCT FROM NEW.policy_version_id
       OR operation_policy_year_start IS DISTINCT FROM NEW.policy_year_start
       OR operation_period_start IS DISTINCT FROM NEW.accrual_period_start
       OR operation_period_end IS DISTINCT FROM NEW.accrual_period_end THEN
        RAISE EXCEPTION 'leave ledger entry does not match its idempotent operation';
    END IF;
    IF (operation_kind = 'INITIAL_ALLOCATION' AND NEW.transaction_type <> 'ALLOCATION')
       OR (operation_kind = 'PERIODIC_ACCRUAL' AND NEW.transaction_type <> 'ACCRUAL')
       OR (operation_kind = 'CARRY_FORWARD' AND NEW.transaction_type <> 'CARRY_FORWARD')
       OR (operation_kind = 'EXPIRY' AND NEW.transaction_type <> 'EXPIRY')
       OR (operation_kind = 'CONSUMPTION' AND NEW.transaction_type <> 'CONSUMPTION')
       OR (operation_kind = 'RESTORATION' AND NEW.transaction_type <> 'RESTORATION')
       OR (operation_kind = 'REVERSAL' AND NEW.transaction_type <> 'REVERSAL') THEN
        RAISE EXCEPTION 'leave ledger transaction type does not match its operation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_balance_operation_entry_validate
    BEFORE INSERT ON leave_balance_entries
    FOR EACH ROW EXECUTE FUNCTION validate_leave_balance_operation_entry();

CREATE FUNCTION prevent_unpaid_leave_balance_entry() RETURNS trigger AS $$
BEGIN
    IF NEW.leave_type = 'UNPAID' THEN
        RAISE EXCEPTION 'unpaid leave does not use a paid balance ledger';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_prevent_unpaid_leave_balance_entry
    BEFORE INSERT ON leave_balance_entries
    FOR EACH ROW EXECUTE FUNCTION prevent_unpaid_leave_balance_entry();

ALTER TABLE employee_employment_periods
    DROP CONSTRAINT ck_employment_period_dates,
    ADD CONSTRAINT ck_employment_period_dates
        CHECK (effective_to IS NULL OR effective_from <= effective_to);

COMMENT ON TABLE leave_balance_operations IS
    'Immutable idempotency and entitlement audit records; ledger entries remain the sole balance source.';
COMMENT ON TABLE leave_balance_entry_allocations IS
    'Immutable source-lot applications used to safely track consumption, restoration, carry-forward and expiry.';
