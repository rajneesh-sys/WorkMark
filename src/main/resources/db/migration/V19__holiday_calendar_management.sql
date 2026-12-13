-- V19: Holiday Calendar Management Tables
-- Implements Phase 1 of WorkMark Release 1.2
-- Creates entities for managing company holiday calendars with multi-level assignments

-- ============================================================================
-- Holiday Calendar Table
-- ============================================================================
CREATE TABLE holiday_calendars (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    calendar_name VARCHAR(200) NOT NULL,
    year INT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    effective_from DATE NOT NULL,
    effective_to DATE,
    created_by UUID NOT NULL,
    updated_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_effective_dates CHECK (effective_from <= effective_to OR effective_to IS NULL)
);

-- Create partial UNIQUE index: only one PUBLISHED calendar per company per year
CREATE UNIQUE INDEX idx_uq_calendar_company_year_published
ON holiday_calendars (company_id, year)
WHERE status = 'PUBLISHED';

CREATE INDEX idx_holiday_calendars_company ON holiday_calendars(company_id);
CREATE INDEX idx_holiday_calendars_year ON holiday_calendars(year);
CREATE INDEX idx_holiday_calendars_status ON holiday_calendars(status);

-- ============================================================================
-- Holidays Table
-- ============================================================================
CREATE TABLE holidays (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    calendar_id UUID NOT NULL REFERENCES holiday_calendars(id) ON DELETE CASCADE,
    holiday_date DATE NOT NULL,
    holiday_name VARCHAR(200) NOT NULL,
    holiday_type VARCHAR(20) NOT NULL DEFAULT 'MANDATORY'
        CHECK (holiday_type IN ('MANDATORY', 'OPTIONAL')),
    description VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_holiday_calendar_date UNIQUE (calendar_id, holiday_date)
);

CREATE INDEX idx_holidays_calendar ON holidays(calendar_id);
CREATE INDEX idx_holidays_date ON holidays(holiday_date);
CREATE INDEX idx_holidays_type ON holidays(holiday_type);

-- ============================================================================
-- Weekly Off Configuration Table
-- ============================================================================
CREATE TABLE weekly_off_configs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    calendar_id UUID NOT NULL REFERENCES holiday_calendars(id) ON DELETE CASCADE,
    day_of_week INT NOT NULL
        CHECK (day_of_week BETWEEN 1 AND 7),
    effective_from DATE,
    effective_to DATE,
    CONSTRAINT chk_effective_dates CHECK (effective_from <= effective_to OR effective_to IS NULL)
);

-- Create unique index with COALESCE expressions to handle NULL effective dates
CREATE UNIQUE INDEX idx_uq_weekly_off_period
ON weekly_off_configs (
    calendar_id,
    day_of_week,
    COALESCE(effective_from, '1900-01-01'::DATE),
    COALESCE(effective_to, '2999-12-31'::DATE)
);

CREATE INDEX idx_weekly_off_calendar ON weekly_off_configs(calendar_id);
CREATE INDEX idx_weekly_off_dow ON weekly_off_configs(day_of_week);

-- ============================================================================
-- Calendar Assignments Table
-- Supports 4 levels of assignment: Employee > Department > Location > Company
-- ============================================================================
CREATE TABLE calendar_assignments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    calendar_id UUID NOT NULL REFERENCES holiday_calendars(id) ON DELETE CASCADE,
    employee_id UUID,
    department_id UUID,
    location_id UUID,
    company_id UUID NOT NULL,
    effective_from DATE NOT NULL,
    effective_to DATE,
    assignment_level VARCHAR(20) NOT NULL
        CHECK (assignment_level IN ('EMPLOYEE', 'DEPARTMENT', 'LOCATION', 'COMPANY')),
    assigned_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_assignment_target CHECK (
        (assignment_level = 'EMPLOYEE' AND employee_id IS NOT NULL AND department_id IS NULL AND location_id IS NULL)
        OR (assignment_level = 'DEPARTMENT' AND department_id IS NOT NULL AND employee_id IS NULL AND location_id IS NULL)
        OR (assignment_level = 'LOCATION' AND location_id IS NOT NULL AND employee_id IS NULL AND department_id IS NULL)
        OR (assignment_level = 'COMPANY' AND employee_id IS NULL AND department_id IS NULL AND location_id IS NULL)
    ),
    CONSTRAINT chk_assignment_dates CHECK (effective_from <= effective_to OR effective_to IS NULL)
);

CREATE INDEX idx_calendar_assignments_calendar ON calendar_assignments(calendar_id);
CREATE INDEX idx_calendar_assignments_employee ON calendar_assignments(employee_id, effective_from, effective_to);
CREATE INDEX idx_calendar_assignments_department ON calendar_assignments(department_id, effective_from);
CREATE INDEX idx_calendar_assignments_location ON calendar_assignments(location_id, effective_from);
CREATE INDEX idx_calendar_assignments_level ON calendar_assignments(assignment_level);

-- ============================================================================
-- Holiday Calendar Audit Trigger
-- Prevents modifications to PUBLISHED calendars after publication
-- Allows lifecycle transitions: DRAFT → PUBLISHED → ARCHIVED
-- ============================================================================
CREATE OR REPLACE FUNCTION enforce_published_calendar_immutability()
RETURNS TRIGGER AS $$
BEGIN
    -- Allow DRAFT → PUBLISHED transition
    IF OLD.status = 'DRAFT' AND NEW.status = 'PUBLISHED' THEN
        RETURN NEW;
    END IF;

    -- Allow PUBLISHED → ARCHIVED transition (documented lifecycle requirement)
    IF OLD.status = 'PUBLISHED' AND NEW.status = 'ARCHIVED' THEN
        RETURN NEW;
    END IF;

    -- Prevent any other modifications to PUBLISHED calendars
    IF OLD.status = 'PUBLISHED' AND (OLD.* != NEW.*) THEN
        RAISE EXCEPTION 'Cannot modify PUBLISHED holiday calendar %. Only ARCHIVED transition is allowed.', OLD.id
            USING ERRCODE = '23505';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_published_calendar_immutability
BEFORE UPDATE ON holiday_calendars
FOR EACH ROW
EXECUTE FUNCTION enforce_published_calendar_immutability();

-- ============================================================================
-- Holiday Immutability Trigger
-- Prevents modification/deletion of holidays after calendar is PUBLISHED
-- ============================================================================
CREATE OR REPLACE FUNCTION enforce_holiday_immutability()
RETURNS TRIGGER AS $$
DECLARE
    calendar_status VARCHAR(20);
BEGIN
    SELECT status INTO calendar_status
    FROM holiday_calendars
    WHERE id = COALESCE(OLD.calendar_id, NEW.calendar_id);

    IF calendar_status = 'PUBLISHED' THEN
        RAISE EXCEPTION 'Cannot modify holidays in a PUBLISHED calendar. Create a new calendar version.'
            USING ERRCODE = '23505';
    END IF;

    RETURN COALESCE(NEW, OLD);
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_holiday_immutability_update
BEFORE UPDATE ON holidays
FOR EACH ROW
EXECUTE FUNCTION enforce_holiday_immutability();

CREATE TRIGGER trg_enforce_holiday_immutability_delete
BEFORE DELETE ON holidays
FOR EACH ROW
EXECUTE FUNCTION enforce_holiday_immutability();

-- ============================================================================
-- Data Consistency Trigger
-- Ensures at most one COMPANY-level assignment per calendar per active period
-- ============================================================================
CREATE OR REPLACE FUNCTION validate_single_company_assignment()
RETURNS TRIGGER AS $$
DECLARE
    existing_count INT;
BEGIN
    IF NEW.assignment_level = 'COMPANY' THEN
        SELECT COUNT(*)
        INTO existing_count
        FROM calendar_assignments
        WHERE calendar_id = NEW.calendar_id
            AND assignment_level = 'COMPANY'
            AND id != COALESCE(OLD.id, NEW.id)
            AND (effective_to IS NULL OR effective_to >= NEW.effective_from)
            AND (NEW.effective_to IS NULL OR effective_from <= NEW.effective_to);

        IF existing_count > 0 THEN
            RAISE EXCEPTION 'Only one COMPANY-level assignment allowed per calendar'
                USING ERRCODE = '23505';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_validate_company_assignment
BEFORE INSERT OR UPDATE ON calendar_assignments
FOR EACH ROW
EXECUTE FUNCTION validate_single_company_assignment();

-- ============================================================================
-- Audit Log Table
-- Tracks all changes to holiday calendars for compliance
-- ============================================================================
CREATE TABLE holiday_calendar_audit_log (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    calendar_id UUID NOT NULL REFERENCES holiday_calendars(id) ON DELETE CASCADE,
    action VARCHAR(20) NOT NULL CHECK (action IN ('CREATE', 'UPDATE', 'PUBLISH', 'ARCHIVE')),
    changed_by UUID NOT NULL,
    old_values JSONB,
    new_values JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_audit_calendar ON holiday_calendar_audit_log(calendar_id);
CREATE INDEX idx_audit_action ON holiday_calendar_audit_log(action);

-- ============================================================================
-- Audit Trigger
-- ============================================================================
CREATE OR REPLACE FUNCTION log_calendar_changes()
RETURNS TRIGGER AS $$
BEGIN
    INSERT INTO holiday_calendar_audit_log (calendar_id, action, changed_by, old_values, new_values)
    VALUES (
        NEW.id,
        CASE
            WHEN TG_OP = 'INSERT' THEN 'CREATE'
            WHEN NEW.status = 'PUBLISHED' AND OLD.status = 'DRAFT' THEN 'PUBLISH'
            WHEN NEW.status = 'ARCHIVED' THEN 'ARCHIVE'
            ELSE 'UPDATE'
        END,
        NEW.updated_by,
        CASE WHEN TG_OP = 'INSERT' THEN NULL ELSE row_to_json(OLD) END,
        row_to_json(NEW)
    );
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_log_calendar_changes
AFTER INSERT OR UPDATE ON holiday_calendars
FOR EACH ROW
EXECUTE FUNCTION log_calendar_changes();

-- ============================================================================
-- View: Resolved Calendar for Employee on Specific Date
-- Returns the effective calendar for an employee considering all assignment levels
-- ============================================================================
CREATE OR REPLACE VIEW v_employee_holiday_calendar AS
SELECT DISTINCT ON (ca.employee_id, ca.effective_from)
    ca.employee_id,
    ca.calendar_id,
    ca.assignment_level,
    ca.effective_from,
    ca.effective_to,
    hc.calendar_name,
    hc.year
FROM calendar_assignments ca
JOIN holiday_calendars hc ON ca.calendar_id = hc.id
WHERE ca.assignment_level IN ('EMPLOYEE', 'DEPARTMENT', 'LOCATION', 'COMPANY')
    AND ca.effective_from <= CURRENT_DATE
    AND (ca.effective_to IS NULL OR ca.effective_to >= CURRENT_DATE)
ORDER BY ca.employee_id, ca.effective_from,
    CASE ca.assignment_level
        WHEN 'EMPLOYEE' THEN 1
        WHEN 'DEPARTMENT' THEN 2
        WHEN 'LOCATION' THEN 3
        WHEN 'COMPANY' THEN 4
    END;

-- ============================================================================
-- Comments
-- ============================================================================
COMMENT ON TABLE holiday_calendars IS 'Stores holiday calendars with lifecycle (DRAFT->PUBLISHED->ARCHIVED)';
COMMENT ON TABLE holidays IS 'Individual holidays within a calendar; immutable once calendar is published';
COMMENT ON TABLE weekly_off_configs IS 'Configurable weekly off days per calendar';
COMMENT ON TABLE calendar_assignments IS 'Multi-level assignment of calendars to employees/departments/locations/company';
COMMENT ON TABLE holiday_calendar_audit_log IS 'Immutable audit trail of calendar changes for compliance';
COMMENT ON VIEW v_employee_holiday_calendar IS 'Resolves effective calendar for employee on current date using precedence rules';
