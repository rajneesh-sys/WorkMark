ALTER TABLE leave_policies
    ADD CONSTRAINT uq_leave_policies_id_company UNIQUE (id, company_id);

CREATE TABLE leave_policy_versions (
    id UUID PRIMARY KEY,
    leave_policy_id UUID NOT NULL,
    company_id UUID NOT NULL REFERENCES companies(id),
    leave_type VARCHAR(20) NOT NULL
        CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED', 'UNPAID')),
    version INTEGER NOT NULL CHECK (version > 0),
    annual_entitlement_days NUMERIC(7,2) NOT NULL DEFAULT 0
        CHECK (annual_entitlement_days >= 0),
    accrual_frequency VARCHAR(16) NOT NULL DEFAULT 'ANNUAL'
        CHECK (accrual_frequency IN ('MONTHLY', 'QUARTERLY', 'ANNUAL')),
    credit_method VARCHAR(16) NOT NULL DEFAULT 'UPFRONT'
        CHECK (credit_method IN ('UPFRONT', 'PERIODIC')),
    prorate_on_joining BOOLEAN NOT NULL DEFAULT TRUE,
    policy_year_type VARCHAR(16) NOT NULL DEFAULT 'CALENDAR'
        CHECK (policy_year_type IN ('CALENDAR', 'CUSTOM')),
    policy_year_start_month INTEGER NOT NULL DEFAULT 1
        CHECK (policy_year_start_month BETWEEN 1 AND 12),
    policy_year_start_day INTEGER NOT NULL DEFAULT 1
        CHECK (policy_year_start_day BETWEEN 1 AND 31),
    effective_from DATE NOT NULL,
    effective_to DATE,
    joining_date_rule VARCHAR(24) NOT NULL DEFAULT 'PRORATE'
        CHECK (joining_date_rule IN ('PRORATE', 'NEXT_ACCRUAL_PERIOD', 'NO_PRORATION')),
    probation_period_days INTEGER CHECK (probation_period_days IS NULL OR probation_period_days >= 0),
    waiting_period_days INTEGER CHECK (waiting_period_days IS NULL OR waiting_period_days >= 0),
    rounding_mode VARCHAR(16) NOT NULL DEFAULT 'HALF_UP'
        CHECK (rounding_mode IN ('UP', 'DOWN', 'HALF_UP', 'HALF_EVEN')),
    rounding_scale INTEGER NOT NULL DEFAULT 2 CHECK (rounding_scale BETWEEN 0 AND 2),
    maximum_balance_days NUMERIC(8,2)
        CHECK (maximum_balance_days IS NULL OR maximum_balance_days >= 0),
    carry_forward_limit_days NUMERIC(7,2) NOT NULL DEFAULT 0
        CHECK (carry_forward_limit_days >= 0),
    carry_forward_expiry_months INTEGER NOT NULL DEFAULT 0
        CHECK (carry_forward_expiry_months BETWEEN 0 AND 120),
    allow_negative_balance BOOLEAN NOT NULL DEFAULT FALSE,
    accrue_during_paid_leave BOOLEAN NOT NULL DEFAULT TRUE,
    accrue_during_unpaid_leave BOOLEAN NOT NULL DEFAULT FALSE,
    eligibility_scope VARCHAR(24) NOT NULL DEFAULT 'ALL_EMPLOYEES'
        CHECK (eligibility_scope IN ('ALL_EMPLOYEES', 'DEPARTMENTS')),
    eligibility_finalized BOOLEAN NOT NULL DEFAULT TRUE,
    automatic_allocation_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_leave_policy_version_policy_tenant
        FOREIGN KEY (leave_policy_id, company_id)
        REFERENCES leave_policies(id, company_id),
    CONSTRAINT fk_leave_policy_version_actor_tenant
        FOREIGN KEY (created_by, company_id)
        REFERENCES user_accounts(id, company_id),
    CONSTRAINT uq_leave_policy_version_sequence
        UNIQUE (leave_policy_id, version),
    CONSTRAINT uq_leave_policy_version_tenant_identity
        UNIQUE (id, company_id),
    CONSTRAINT ck_leave_policy_version_dates
        CHECK (effective_to IS NULL OR effective_from <= effective_to),
    CONSTRAINT ck_leave_policy_version_calendar_start
        CHECK (
            policy_year_type <> 'CALENDAR'
            OR (policy_year_start_month = 1 AND policy_year_start_day = 1)
        ),
    CONSTRAINT ck_leave_policy_version_unpaid
        CHECK (
            leave_type <> 'UNPAID'
            OR (annual_entitlement_days = 0 AND automatic_allocation_enabled = FALSE)
        ),
    CONSTRAINT ck_leave_policy_version_unfinalized_inactive
        CHECK (
            eligibility_finalized
            OR (active = FALSE AND automatic_allocation_enabled = FALSE)
        )
);

ALTER TABLE leave_policy_versions
    ADD CONSTRAINT ex_leave_policy_version_effective_periods
    EXCLUDE USING gist (
        company_id WITH =,
        leave_type WITH =,
        daterange(effective_from, effective_to, '[]') WITH &&
    );

CREATE INDEX idx_leave_policy_versions_company_type_effective
    ON leave_policy_versions(company_id, leave_type, effective_from DESC, version DESC);

CREATE TABLE leave_policy_version_departments (
    policy_version_id UUID NOT NULL,
    company_id UUID NOT NULL,
    department_id UUID NOT NULL,
    PRIMARY KEY (policy_version_id, department_id),
    CONSTRAINT fk_leave_policy_department_policy_tenant
        FOREIGN KEY (policy_version_id, company_id)
        REFERENCES leave_policy_versions(id, company_id),
    CONSTRAINT fk_leave_policy_department_department_tenant
        FOREIGN KEY (department_id, company_id)
        REFERENCES departments(id, company_id)
);

CREATE INDEX idx_leave_policy_version_departments_company_department
    ON leave_policy_version_departments(company_id, department_id);

CREATE FUNCTION prevent_leave_policy_department_mutation() RETURNS trigger AS $$
DECLARE
    finalized BOOLEAN;
BEGIN
    IF TG_OP = 'INSERT' THEN
        SELECT eligibility_finalized INTO finalized
        FROM leave_policy_versions
        WHERE id = NEW.policy_version_id;
        IF finalized = FALSE THEN
            RETURN NEW;
        END IF;
    END IF;
    RAISE EXCEPTION 'leave policy version eligibility is immutable';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_policy_version_departments_immutable
    BEFORE INSERT OR UPDATE OR DELETE ON leave_policy_version_departments
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_policy_department_mutation();

CREATE FUNCTION validate_leave_policy_version_eligibility() RETURNS trigger AS $$
DECLARE
    has_departments BOOLEAN;
BEGIN
    SELECT EXISTS (
        SELECT 1 FROM leave_policy_version_departments department_scope
        WHERE department_scope.policy_version_id = NEW.id
          AND department_scope.company_id = NEW.company_id
    ) INTO has_departments;

    IF NEW.eligibility_finalized
       AND ((NEW.eligibility_scope = 'DEPARTMENTS' AND NOT has_departments)
            OR (NEW.eligibility_scope = 'ALL_EMPLOYEES' AND has_departments)) THEN
        RAISE EXCEPTION 'leave policy version department eligibility does not match its scope';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_leave_policy_version_eligibility_consistent
    AFTER INSERT OR UPDATE ON leave_policy_versions
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION validate_leave_policy_version_eligibility();

CREATE FUNCTION prevent_leave_policy_version_mutation() RETURNS trigger AS $$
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
    RAISE EXCEPTION 'leave policy versions are immutable except for one-time period closure';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_policy_versions_immutable
    BEFORE UPDATE OR DELETE ON leave_policy_versions
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_policy_version_mutation();

CREATE TABLE employee_employment_periods (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL,
    employee_id UUID NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    recorded_by UUID NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_employment_period_employee_tenant
        FOREIGN KEY (employee_id, company_id)
        REFERENCES employees(id, company_id),
    CONSTRAINT fk_employment_period_actor_tenant
        FOREIGN KEY (recorded_by, company_id)
        REFERENCES user_accounts(id, company_id),
    CONSTRAINT uq_employment_period_id_company UNIQUE (id, company_id),
    CONSTRAINT ck_employment_period_dates
        CHECK (effective_to IS NULL OR effective_from < effective_to)
);

ALTER TABLE employee_employment_periods
    ADD CONSTRAINT ex_employment_period_no_overlap
    EXCLUDE USING gist (
        company_id WITH =,
        employee_id WITH =,
        daterange(effective_from, effective_to, '[)') WITH &&
    );

CREATE INDEX idx_employment_periods_employee_start
    ON employee_employment_periods(company_id, employee_id, effective_from DESC);

CREATE FUNCTION prevent_employment_period_mutation() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'UPDATE'
       AND OLD.effective_to IS NULL
       AND NEW.effective_to IS NOT NULL
       AND (to_jsonb(OLD) - 'effective_to' - 'updated_at')
           = (to_jsonb(NEW) - 'effective_to' - 'updated_at') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'employment periods are immutable except for one-time period closure';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_employment_periods_immutable
    BEFORE UPDATE OR DELETE ON employee_employment_periods
    FOR EACH ROW EXECUTE FUNCTION prevent_employment_period_mutation();

CREATE TABLE employee_employment_history (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL,
    employee_id UUID NOT NULL,
    event_type VARCHAR(32) NOT NULL
        CHECK (event_type IN ('HIRED', 'DEACTIVATED', 'REACTIVATED', 'JOINING_DATE_CORRECTED')),
    effective_on DATE NOT NULL,
    previous_status VARCHAR(20)
        CHECK (previous_status IS NULL OR previous_status IN ('ACTIVE', 'INACTIVE')),
    new_status VARCHAR(20)
        CHECK (new_status IS NULL OR new_status IN ('ACTIVE', 'INACTIVE')),
    previous_joining_date DATE,
    new_joining_date DATE,
    actor_id UUID NOT NULL,
    reason VARCHAR(1000) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_employment_history_employee_tenant
        FOREIGN KEY (employee_id, company_id)
        REFERENCES employees(id, company_id),
    CONSTRAINT fk_employment_history_actor_tenant
        FOREIGN KEY (actor_id, company_id)
        REFERENCES user_accounts(id, company_id),
    CONSTRAINT ck_employment_history_event_data CHECK (
        (event_type = 'HIRED' AND previous_status IS NULL AND new_status = 'ACTIVE')
        OR (event_type = 'DEACTIVATED' AND previous_status = 'ACTIVE' AND new_status = 'INACTIVE')
        OR (event_type = 'REACTIVATED' AND previous_status = 'INACTIVE' AND new_status = 'ACTIVE')
        OR (event_type = 'JOINING_DATE_CORRECTED'
            AND previous_joining_date IS NOT NULL AND new_joining_date IS NOT NULL
            AND previous_joining_date <> new_joining_date)
    )
);

CREATE INDEX idx_employment_history_employee_effective
    ON employee_employment_history(company_id, employee_id, effective_on DESC, created_at DESC);

CREATE TRIGGER trg_employment_history_immutable
    BEFORE UPDATE OR DELETE ON employee_employment_history
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_audit_mutation();

INSERT INTO leave_policy_versions (
    id, leave_policy_id, company_id, leave_type, version, annual_entitlement_days,
    accrual_frequency, credit_method, prorate_on_joining, policy_year_type,
    policy_year_start_month, policy_year_start_day, effective_from, effective_to,
    joining_date_rule, probation_period_days, waiting_period_days, rounding_mode,
    rounding_scale, maximum_balance_days, carry_forward_limit_days,
    carry_forward_expiry_months, allow_negative_balance, accrue_during_paid_leave,
    accrue_during_unpaid_leave, eligibility_scope, eligibility_finalized,
    automatic_allocation_enabled, active, created_by, created_at, updated_at
)
SELECT
    gen_random_uuid(), policy.id, policy.company_id, policy.leave_type, 1,
    CASE WHEN policy.leave_type = 'UNPAID' THEN 0 ELSE policy.annual_allocation_days END,
    'ANNUAL', 'UPFRONT', TRUE, 'CALENDAR', 1, 1,
    (CURRENT_TIMESTAMP AT TIME ZONE company.time_zone_id)::date, NULL,
    'PRORATE', NULL, NULL, 'HALF_UP', 2, NULL,
    CASE WHEN policy.leave_type = 'UNPAID' THEN 0 ELSE policy.carry_forward_limit_days END,
    CASE WHEN policy.leave_type = 'UNPAID' THEN 0 ELSE policy.carry_forward_expiry_months END,
    policy.allow_negative_balance, TRUE, FALSE, 'ALL_EMPLOYEES', TRUE,
    FALSE, policy.active, NULL, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM leave_policies policy
JOIN companies company ON company.id = policy.company_id;

COMMENT ON TABLE leave_policy_versions IS
    'Immutable, tenant-scoped leave policy snapshots; allocation is disabled on migration backfill.';
COMMENT ON TABLE leave_policy_version_departments IS
    'Department eligibility for a policy version; empty means all company employees only when scope is ALL_EMPLOYEES.';
COMMENT ON TABLE employee_employment_periods IS
    'Audited eligibility intervals using inclusive effective_from and exclusive effective_to dates.';
COMMENT ON TABLE employee_employment_history IS
    'Immutable effective-dated employment events; historical rows are intentionally not inferred or backfilled.';
