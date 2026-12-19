CREATE TABLE leave_balance_source_lot_retirements (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL,
    employee_id UUID NOT NULL,
    leave_type VARCHAR(20) NOT NULL CHECK (leave_type IN ('CASUAL', 'SICK', 'EARNED')),
    source_entry_id UUID NOT NULL,
    retired_at TIMESTAMPTZ NOT NULL,
    retirement_reason VARCHAR(32) NOT NULL
        CHECK (retirement_reason IN ('POLICY_YEAR_END')),
    actor_id UUID NOT NULL,
    reason VARCHAR(1000) NOT NULL CHECK (length(trim(reason)) > 0),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_leave_balance_source_lot_retirement
        UNIQUE (source_entry_id, retirement_reason),
    CONSTRAINT fk_leave_balance_source_retirement_employee_tenant
        FOREIGN KEY (employee_id, company_id) REFERENCES employees(id, company_id),
    CONSTRAINT fk_leave_balance_source_retirement_entry_tenant
        FOREIGN KEY (source_entry_id, company_id) REFERENCES leave_balance_entries(id, company_id),
    CONSTRAINT fk_leave_balance_source_retirement_actor_tenant
        FOREIGN KEY (actor_id, company_id) REFERENCES user_accounts(id, company_id)
);

CREATE INDEX idx_leave_balance_source_retirements_as_of
    ON leave_balance_source_lot_retirements(company_id, source_entry_id, retired_at);

CREATE TRIGGER trg_leave_balance_source_retirements_immutable
    BEFORE UPDATE OR DELETE ON leave_balance_source_lot_retirements
    FOR EACH ROW EXECUTE FUNCTION prevent_leave_audit_mutation();

ALTER TABLE employee_employment_history
    DROP CONSTRAINT ck_employment_history_event_data,
    ADD CONSTRAINT ck_employment_history_event_data CHECK (COALESCE((
        (event_type = 'HIRED' AND previous_status IS NULL AND new_status = 'ACTIVE')
        OR (event_type = 'DEACTIVATED' AND previous_status = 'ACTIVE' AND new_status = 'INACTIVE')
        OR (event_type = 'REACTIVATED' AND previous_status = 'INACTIVE' AND new_status = 'ACTIVE')
        OR (event_type = 'JOINING_DATE_CORRECTED'
            AND previous_joining_date IS NOT NULL AND new_joining_date IS NOT NULL
            AND previous_joining_date <> new_joining_date)
    ), FALSE));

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
       AND OLD.eligibility_scope = 'DEPARTMENTS'
       AND OLD.eligibility_finalized = TRUE
       AND NEW.eligibility_finalized = TRUE
       AND OLD.active = TRUE
       AND NEW.active = TRUE
       AND (to_jsonb(OLD) - 'automatic_allocation_enabled' - 'updated_at')
           = (to_jsonb(NEW) - 'automatic_allocation_enabled' - 'updated_at') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'leave policy versions are immutable except for guarded lifecycle transitions';
END;
$$ LANGUAGE plpgsql;
