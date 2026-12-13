# WorkMark Release 1.2 — Technical Design

**Document Version:** 1.0  
**Date:** 2026-12-13  
**Status:** Phase 0 — Read-only Audit

---

## 1. Database Schema Design (Flyway Migrations V19+)

### 1.1 Holiday Calendar Tables (V19)

```sql
CREATE TABLE holiday_calendars (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id),
    calendar_name VARCHAR(200) NOT NULL,
    year INT NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    effective_from DATE NOT NULL,
    effective_to DATE,
    created_by UUID NOT NULL,
    updated_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_calendar_company_year UNIQUE (company_id, year, status)
        WHERE status = 'PUBLISHED'
);

CREATE TABLE holidays (
    id UUID PRIMARY KEY,
    calendar_id UUID NOT NULL REFERENCES holiday_calendars(id),
    holiday_date DATE NOT NULL,
    holiday_name VARCHAR(200) NOT NULL,
    holiday_type VARCHAR(20) NOT NULL CHECK (holiday_type IN ('MANDATORY', 'OPTIONAL')),
    description VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_holiday_calendar_date UNIQUE (calendar_id, holiday_date)
);

CREATE TABLE weekly_off_configs (
    id UUID PRIMARY KEY,
    calendar_id UUID NOT NULL REFERENCES holiday_calendars(id),
    day_of_week INT NOT NULL CHECK (day_of_week BETWEEN 1 AND 7),
    effective_from DATE,
    effective_to DATE,
    CONSTRAINT uq_weekly_off_period UNIQUE (calendar_id, day_of_week, effective_from, effective_to)
);

CREATE TABLE calendar_assignments (
    id UUID PRIMARY KEY,
    calendar_id UUID NOT NULL REFERENCES holiday_calendars(id),
    employee_id UUID,
    department_id UUID,
    location_id UUID,
    effective_from DATE NOT NULL,
    effective_to DATE,
    assignment_level VARCHAR(20) NOT NULL CHECK (assignment_level IN ('EMPLOYEE', 'DEPARTMENT', 'LOCATION', 'COMPANY')),
    assigned_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT chk_assignment_target CHECK (
        (assignment_level = 'EMPLOYEE' AND employee_id IS NOT NULL AND department_id IS NULL AND location_id IS NULL)
        OR (assignment_level = 'DEPARTMENT' AND department_id IS NOT NULL AND employee_id IS NULL AND location_id IS NULL)
        OR (assignment_level = 'LOCATION' AND location_id IS NOT NULL AND employee_id IS NULL AND department_id IS NULL)
        OR (assignment_level = 'COMPANY' AND employee_id IS NULL AND department_id IS NULL AND location_id IS NULL)
    )
);

CREATE INDEX idx_holidays_calendar_date ON holidays(calendar_id, holiday_date);
CREATE INDEX idx_calendar_assignments_employee ON calendar_assignments(employee_id, effective_from);
```

### 1.2 Leave Policy Tables (V20)

```sql
CREATE TABLE leave_types (
    id UUID PRIMARY KEY,
    code VARCHAR(20) NOT NULL UNIQUE,
    display_name VARCHAR(100) NOT NULL,
    category VARCHAR(20) NOT NULL CHECK (category IN ('PAID', 'UNPAID', 'COMPENSATORY')),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL
);

-- Drop existing constraint on leave_requests.leave_type, migrate to FK
ALTER TABLE leave_requests
    ADD COLUMN leave_type_id UUID REFERENCES leave_types(id);

-- Populate with existing types (CASUAL, SICK, EARNED, UNPAID)
INSERT INTO leave_types (id, code, display_name, category) VALUES
    (uuid_v4(), 'CASUAL', 'Casual Leave', 'PAID'),
    (uuid_v4(), 'SICK', 'Sick Leave', 'PAID'),
    (uuid_v4(), 'EARNED', 'Earned Leave', 'PAID'),
    (uuid_v4(), 'UNPAID', 'Unpaid Leave', 'UNPAID');

CREATE TABLE leave_policies (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id),
    leave_type_id UUID NOT NULL REFERENCES leave_types(id),
    policy_name VARCHAR(200) NOT NULL,
    version INT NOT NULL DEFAULT 1,
    status VARCHAR(20) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED', 'ARCHIVED')),
    effective_from DATE NOT NULL,
    effective_to DATE,
    superseded_on DATE,
    annual_allocation_days NUMERIC(7,2),
    monthly_accrual_days NUMERIC(7,2),
    quarterly_accrual_days NUMERIC(7,2),
    annual_accrual_days NUMERIC(7,2),
    carry_forward_limit_days NUMERIC(7,2) NOT NULL CHECK (carry_forward_limit_days >= 0),
    carry_forward_expiry_months INT NOT NULL CHECK (carry_forward_expiry_months >= 0),
    allow_negative_balance BOOLEAN NOT NULL DEFAULT FALSE,
    half_day_value NUMERIC(2,1) NOT NULL DEFAULT 0.5 CHECK (half_day_value > 0 AND half_day_value < 1),
    probation_period_days INT NOT NULL DEFAULT 0,
    probation_leave_allowance NUMERIC(7,2),
    max_accumulation_limit NUMERIC(7,2),
    sandwich_leave_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    supporting_documents_required BOOLEAN NOT NULL DEFAULT FALSE,
    encashment_eligible BOOLEAN NOT NULL DEFAULT FALSE,
    eligibility_criteria JSONB,
    created_by UUID NOT NULL,
    updated_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_policy_company_type_version UNIQUE (company_id, leave_type_id, version),
    CONSTRAINT chk_accrual_config CHECK (
        (annual_allocation_days IS NOT NULL AND annual_allocation_days >= 0)
        OR monthly_accrual_days IS NOT NULL
        OR quarterly_accrual_days IS NOT NULL
        OR annual_accrual_days IS NOT NULL
    )
);

CREATE TABLE leave_policy_assignments (
    id UUID PRIMARY KEY,
    employee_id UUID NOT NULL,
    company_id UUID NOT NULL,
    leave_type_id UUID NOT NULL,
    policy_id UUID NOT NULL REFERENCES leave_policies(id),
    effective_from DATE NOT NULL,
    effective_to DATE,
    assigned_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_assign_employee FOREIGN KEY (employee_id, company_id)
        REFERENCES employees(id, company_id),
    CONSTRAINT fk_assign_actor FOREIGN KEY (assigned_by, company_id)
        REFERENCES user_accounts(id, company_id),
    CONSTRAINT uq_policy_assignment UNIQUE (employee_id, leave_type_id, effective_from, effective_to)
);

CREATE INDEX idx_policy_assignments_employee ON leave_policy_assignments(employee_id, effective_from);

-- Add policy_id FK to leave_requests (nullable for backward compat)
ALTER TABLE leave_requests
    ADD COLUMN policy_id UUID REFERENCES leave_policies(id);

-- Add accrual_period to leave_balance_entries for idempotency
ALTER TABLE leave_balance_entries
    ADD COLUMN accrual_period VARCHAR(20),
    ADD COLUMN policy_version_id UUID;
```

### 1.3 Attendance Policy Tables (V21)

```sql
CREATE TABLE attendance_policies (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL UNIQUE REFERENCES companies(id),
    policy_name VARCHAR(200) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED', 'ARCHIVED')),
    version INT NOT NULL DEFAULT 1,
    effective_from DATE NOT NULL,
    effective_to DATE,
    work_start_time TIME NOT NULL,
    work_end_time TIME NOT NULL,
    min_hours_full_day INT NOT NULL CHECK (min_hours_full_day > 0),
    min_hours_half_day INT NOT NULL CHECK (min_hours_half_day > 0 AND min_hours_half_day < min_hours_full_day),
    late_grace_minutes INT NOT NULL DEFAULT 0,
    early_departure_grace_minutes INT NOT NULL DEFAULT 0,
    flexible_hours_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    overnight_shift_support BOOLEAN NOT NULL DEFAULT FALSE,
    weekly_offs JSONB NOT NULL,
    created_by UUID NOT NULL,
    updated_by UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_attendance_policy_company_version UNIQUE (company_id, version)
);

-- Add policy_id to attendance table
ALTER TABLE attendance
    ADD COLUMN policy_id UUID REFERENCES attendance_policies(id),
    ADD COLUMN calculated_on TIMESTAMPTZ;

-- Create immutable audit table for attendance policy changes
CREATE TABLE attendance_policy_history (
    id UUID PRIMARY KEY,
    policy_id UUID NOT NULL REFERENCES attendance_policies(id),
    previous_version INT,
    new_version INT NOT NULL,
    change_summary JSONB NOT NULL,
    effective_from DATE NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);
```

### 1.4 Regularization Tables (V22)

```sql
CREATE TABLE regularization_requests (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL,
    employee_id UUID NOT NULL,
    attendance_date DATE NOT NULL,
    correction_type VARCHAR(20) NOT NULL CHECK (correction_type IN (
        'MISSED_CHECK_IN', 'MISSED_CHECK_OUT', 'INCORRECT_CHECK_IN', 'INCORRECT_CHECK_OUT',
        'INCORRECT_ABSENCE', 'WORK_FROM_HOME', 'ON_DUTY', 'TECHNICAL_ISSUE', 'OTHER'
    )),
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'WITHDRAWN')),
    original_attendance_data JSONB NOT NULL,
    proposed_check_in_time TIMESTAMPTZ,
    proposed_check_out_time TIMESTAMPTZ,
    proposed_status VARCHAR(20),
    employee_reason VARCHAR(1000) NOT NULL,
    submitted_by UUID NOT NULL,
    submitted_at TIMESTAMPTZ NOT NULL,
    approved_by UUID,
    approval_reason VARCHAR(1000),
    approved_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT fk_reg_employee FOREIGN KEY (employee_id, company_id)
        REFERENCES employees(id, company_id),
    CONSTRAINT fk_reg_submitter FOREIGN KEY (submitted_by, company_id)
        REFERENCES user_accounts(id, company_id),
    CONSTRAINT fk_reg_approver FOREIGN KEY (approved_by, company_id)
        REFERENCES user_accounts(id, company_id)
);

CREATE TABLE regularization_history (
    id UUID PRIMARY KEY,
    request_id UUID NOT NULL REFERENCES regularization_requests(id),
    status_before VARCHAR(20),
    status_after VARCHAR(20) NOT NULL,
    action_by UUID NOT NULL,
    action_reason VARCHAR(1000),
    action_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_regularization_pending ON regularization_requests(company_id, status)
    WHERE status = 'PENDING';
CREATE INDEX idx_regularization_employee_date ON regularization_requests(employee_id, attendance_date);
```

---

## 2. Module Architecture Changes

### 2.1 New Backend Modules

```
com.workmark.holiday/
├── entity/
│   ├── HolidayCalendar.java
│   ├── Holiday.java
│   ├── WeeklyOff.java
│   └── CalendarAssignment.java
├── dto/
│   ├── HolidayCalendarRequest.java
│   ├── HolidayCalendarView.java
│   ├── HolidayImportRequest.java
│   └── HolidayView.java
├── repository/
│   ├── HolidayCalendarRepository.java
│   ├── HolidayRepository.java
│   └── CalendarAssignmentRepository.java
├── service/
│   ├── HolidayCalendarService.java
│   ├── HolidayImportService.java
│   └── CalendarAssignmentService.java
├── controller/
│   └── HolidayCalendarController.java
└── validator/
    └── HolidayValidator.java

com.workmark.policy.leave/
├── entity/
│   ├── LeaveType.java (new)
│   ├── LeavePolicy.java (enhanced)
│   ├── LeavePolicyAssignment.java
│   └── LeavePolicyHistory.java
├── service/
│   ├── LeavePolicyService.java
│   ├── AccrualProcessingService.java
│   └── LeaveBalanceCalculator.java
├── controller/
│   └── LeavePolicyController.java
└── job/
    └── AccrualScheduledJob.java

com.workmark.policy.attendance/
├── entity/
│   ├── AttendancePolicy.java
│   ├── AttendancePolicyHistory.java
├── dto/
│   ├── AttendancePolicyRequest.java
│   └── AttendancePolicyView.java
├── service/
│   ├── AttendancePolicyService.java
│   └── AttendanceStatusCalculator.java (refactored)
├── controller/
│   └── AttendancePolicyController.java
└── calculator/
    └── StatusCalculationEngine.java

com.workmark.regularization/
├── entity/
│   ├── RegularizationRequest.java
│   └── RegularizationHistory.java
├── dto/
│   ├── RegularizationRequest.java (DTO)
│   ├── RegularizationView.java
│   └── BulkApprovalRequest.java
├── service/
│   ├── RegularizationService.java
│   └── RegularizationNotificationService.java
├── controller/
│   └── RegularizationController.java
└── validator/
    └── RegularizationValidator.java
```

### 2.2 Service Layer Interactions

**Flow Diagram (Simplified):**

```
Leave Request Submission
  ↓
LeaveService.apply()
  ├→ Resolve applicable LeavePolicy (by effective_date)
  ├→ Check holiday calendar for leave dates
  ├→ Adjust leave_days if holidays found
  └→ Create LeaveBalanceEntry(CONSUMPTION)

Holiday Calendar Change
  ↓
HolidayCalendarService.publish()
  ├→ Trigger future leave recalculation (optional)
  └→ Update AttendanceStatusCalculator cache

Attendance Record Creation
  ↓
AttendanceService.checkOut()
  ├→ Resolve applicable AttendancePolicy (by effective_date)
  ├→ Resolve applicable HolidayCalendar (by effective_date)
  ├→ Call StatusCalculationEngine.calculate()
  │   ├→ Check if holiday → HOLIDAY
  │   ├→ Check if leave → ON_LEAVE
  │   ├→ Check weekly off → WEEKLY_OFF
  │   ├→ Check regularization → WFH/ON_DUTY
  │   └→ Calculate working minutes → PRESENT/HALF_DAY/LATE/ABSENT
  └→ Store calculated status

Regularization Submission
  ↓
RegularizationService.submit()
  ├→ Validate deadline and monthly limits
  ├→ Create RegularizationRequest(PENDING)
  └→ Notify assigned manager

Regularization Approval
  ↓
RegularizationService.approve()
  ├→ Create RegularizationHistory entry
  ├→ Update Attendance.status (or create if missing)
  ├→ Trigger AttendanceStatusCalculator.recalculate()
  └→ Notify employee
```

---

## 3. API Contracts (OpenAPI 3.0)

### 3.1 Holiday Calendar APIs

**POST /api/v1/holidays/calendars**
- Create new holiday calendar
- Request: HolidayCalendarRequest { name, year, company_id, effective_from }
- Response: HolidayCalendarView { id, status: DRAFT, ... }

**GET /api/v1/holidays/calendars/:id**
- Retrieve calendar details
- Includes: holidays, weekly offs, assignments

**POST /api/v1/holidays/calendars/:id/publish**
- Publish calendar (DRAFT → PUBLISHED)
- Becomes immutable

**GET /api/v1/holidays/calendars/:id/holidays**
- List holidays in calendar
- Paginated

**POST /api/v1/holidays/calendars/:id/holidays**
- Add holiday to calendar
- Request: Holiday { date, name, type }

**POST /api/v1/holidays/import**
- Bulk import holidays from CSV/XLSX
- Request: FormData { file, calendar_id }
- Response: ImportPreviewView { count, preview_rows, validation_errors }

**POST /api/v1/holidays/import/:importId/confirm**
- Confirm import after preview

### 3.2 Leave Policy APIs

**POST /api/v1/policies/leave**
- Create new leave policy
- Request: LeavePolicyRequest { leave_type, annual_allocation, carry_forward_limit, ... }
- Response: LeavePolicyView { id, version: 1, status: DRAFT }

**GET /api/v1/policies/leave/:id**
- Get specific policy version

**POST /api/v1/policies/leave/:id/publish**
- Publish policy (creates immutable version)

**GET /api/v1/policies/leave**
- List all policies for company
- Filter by status, leave_type

**POST /api/v1/policies/leave/:id/assign**
- Assign policy to employee
- Request: { employee_id, effective_from, effective_to }

### 3.3 Attendance Policy APIs

**POST /api/v1/policies/attendance**
- Create attendance policy
- Request: { work_start_time, work_end_time, min_hours_full_day, ... }

**GET /api/v1/policies/attendance**
- Get company's current attendance policy

**POST /api/v1/policies/attendance/:id/publish**
- Publish policy

### 3.4 Regularization APIs

**POST /api/v1/regularization**
- Submit regularization request
- Request: { attendance_date, correction_type, proposed_check_in, reason }
- Response: { id, status: PENDING }

**GET /api/v1/regularization**
- List my requests (employee) or pending requests (manager/HR)
- Paginated, filterable

**GET /api/v1/regularization/:id**
- Get request details

**POST /api/v1/regularization/:id/approve**
- Approve request (manager or HR)
- Request: { approval_reason }

**POST /api/v1/regularization/:id/reject**
- Reject request (manager or HR)
- Request: { rejection_reason }

**POST /api/v1/regularization/:id/withdraw**
- Withdraw pending request (employee only)

**POST /api/v1/regularization/bulk-approve**
- Bulk approve similar requests (HR only)
- Request: { request_ids }

---

## 4. Frontend Component Structure

### 4.1 New Pages

```
src/features/holidays/
├── pages/
│   ├── HolidayCalendarList.tsx
│   ├── HolidayCalendarDetail.tsx
│   ├── HolidayCalendarForm.tsx
│   ├── HolidayImportPage.tsx
│   └── HolidayImportPreview.tsx
├── components/
│   ├── HolidayTable.tsx
│   ├── HolidayForm.tsx
│   └── WeeklyOffSelector.tsx
└── hooks/
    └── useHolidayCalendars.ts

src/features/policy/
├── pages/
│   ├── LeavePolicyList.tsx
│   ├── LeavePolicyForm.tsx
│   ├── AttendancePolicyForm.tsx
│   └── PolicyAssignmentPage.tsx
├── components/
│   ├── LeavePolicyCard.tsx
│   ├── AccrualScheduleConfig.tsx
│   └── EligibilityFilter.tsx
└── hooks/
    ├── useLeavePolicies.ts
    └── useAttendancePolicy.ts

src/features/regularization/
├── pages/
│   ├── RegularizationList.tsx
│   ├── RegularizationForm.tsx
│   ├── RegularizationApproval.tsx
│   └── RegularizationBulkApproval.tsx
├── components/
│   ├── RegularizationRequestCard.tsx
│   ├── CorrectionTypeSelector.tsx
│   └── ApprovalWorkflow.tsx
└── hooks/
    ├── useRegularization.ts
    └── useRegularizationPending.ts

src/features/attendance/
└── pages/
    └── AttendanceCorrectionForm.tsx (modified)
```

### 4.2 Updated Pages

**Employee Dashboard:**
- Add "Next Holiday" widget
- Add "Pending Regularization" widget

**Leave Management:**
- Modify leave apply form to show holiday-adjusted days
- Add policy version history view

**Attendance:**
- Add attendance regularization card
- Link to regularization workflow

---

## 5. Database Migration Strategy

### 5.1 Migration Checklist

**V19 (Holiday Calendar):**
- Create holiday calendar tables
- Create indexes for query performance
- Backfill with existing company data

**V20 (Leave Policy Versioning):**
- Create leave_types table
- Create versioned leave_policies table
- Migrate existing policies to v1 with PUBLISHED status
- Add policy_id FKs
- Create opening ALLOCATION entries for existing balances

**V21 (Attendance Policy):**
- Create attendance_policies table
- Migrate defaults from hardcoded values
- Add policy_id to attendance table

**V22 (Regularization):**
- Create regularization tables
- Create indexes for pending requests

### 5.2 Data Backfill Procedure

**Opening Balances (V20):**
```sql
INSERT INTO leave_balance_entries (
    id, company_id, employee_id, leave_type, transaction_type, 
    delta_days, reason, effective_at, created_at
)
SELECT 
    uuid_generate_v4(),
    c.id,
    e.id,
    'CASUAL',
    'ALLOCATION',
    -- Calculate current balance from existing ledger
    (SELECT COALESCE(SUM(delta_days), 0) 
     FROM leave_balance_entries 
     WHERE employee_id = e.id AND leave_type = 'CASUAL'),
    'Opening balance from Release 1.1',
    NOW(),
    NOW()
FROM companies c, employees e
WHERE e.company_id = c.id;
```

**Default Policies (V20):**
```sql
INSERT INTO leave_policies (...)
SELECT ...
FROM leave_types lt
CROSS JOIN companies c
WHERE ... -- Create one policy per (company, leave_type)
```

---

## 6. Security Considerations

**Authorization Changes:**
- Holiday calendar: HR/COMPANY_ADMIN edit; EMPLOYEE/MANAGER read
- Leave policy: HR/COMPANY_ADMIN edit; ALL read
- Attendance policy: COMPANY_ADMIN edit; ALL read
- Regularization: EMPLOYEE submit; MANAGER approve; HR override

**Tenant Isolation:**
- All queries filtered by company_id
- Regularization limited to employees in employee's company
- Policies isolated per company (FK)

**Data Protection:**
- Immutable audit trail for all policy changes
- Regularization decisions logged
- No sensitive employee data in audit tables

---

## 7. Performance Considerations

**Indexing Strategy:**
- holiday_date index on holidays (for date range queries)
- effective_from index on policies (for applicable policy lookup)
- employee_id index on regularization (for manager inbox)
- compound indexes on (company_id, status) for filtering

**Caching:**
- Holiday calendars cached at application level (refresh on publish)
- Policies cached per company (refresh on change)
- Attendance policy cached (refresh on change)

**Query Optimization:**
- Pre-filter by company_id before date ranges
- Use pagination for all list endpoints
- Avoid N+1 queries (use JOIN, not loop)

---

## 8. Known Risks and Mitigation

**Risk 1: Circular Holiday-Leave-Attendance Dependency**
- Mitigation: Well-defined precedence rules; deterministic calculation

**Risk 2: Policy Versioning Complexity**
- Mitigation: Use effective_date and version number; test scenarios

**Risk 3: Accrual Idempotency**
- Mitigation: Unique constraint on (employee, leave_type, period); test retry scenarios

**Risk 4: Regularization Approval Loop**
- Mitigation: Clear workflow; prevent duplicate approval; audit trail

---

**Next Step:** Database migration design and implementation planning
