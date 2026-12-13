# WorkMark Release 1.2 — Functional Requirements

**Document Version:** 1.0  
**Date:** 2026-12-13  
**Status:** Phase 0 — Read-only Audit

---

## Executive Summary

This document details the functional requirements for WorkMark Release 1.2: Holiday Calendar Management, Configurable Leave Policies, Attendance Policies, and Attendance Regularization. All requirements must preserve backward compatibility with Releases 1.0 and 1.1.

---

## 1. Holiday Calendar Management (Phase 1)

### 1.1 Holiday Definition

**Entity:** Holiday  
**Scope:** Company-wide or location-specific  
**Attributes:**
- Holiday name (e.g., "New Year", "Republic Day")
- Holiday date (DATE in company timezone)
- Holiday type (enum): MANDATORY, OPTIONAL
- Description (optional)
- Effective date (business date when holiday becomes valid)
- Expiry date (optional; allows historical holidays to age out)
- Created by (audit)
- Applicable locations or organizational groups (nullable; if null, company-wide)
- Holiday calendar ID (FK to Holiday Calendar)

**Business Rules:**
- Holiday name and date must be unique within a calendar for a given year
- Cannot define a holiday before the company's founding date
- Cannot define a holiday more than 10 years in advance (prevents bloat)
- Mandatory holidays always reduce leave calculations
- Optional holidays are treated as regular working days unless explicitly selected in leave calculations
- Holidays cannot be edited after the effective date has passed (audit integrity)

### 1.2 Holiday Calendar Management

**Entity:** Holiday Calendar  
**Scope:** Per company, year-wise  
**Attributes:**
- Calendar name (e.g., "India 2026", "Singapore 2026")
- Year (INT, e.g., 2026)
- Company ID (FK)
- Status: DRAFT, PUBLISHED, ARCHIVED
- Effective date (when calendar becomes active)
- Assigned to employees (many-to-many relationship)
- Assigned to locations (many-to-many relationship)
- Created by, updated by (audit)

**Business Rules:**
- One active calendar per company per year
- Companies can have multiple calendar options (but only one is active)
- Calendar can be PUBLISHED only if it has at least one holiday defined
- Once PUBLISHED, calendar is immutable; changes create a new calendar version
- Calendars assigned to employees override company-default calendar
- If no calendar is assigned to employee, company-default is used
- ARCHIVED calendars are retained for historical reference

### 1.3 Weekly Off Management

**Entity:** Weekly Off Configuration  
**Scope:** Per holiday calendar (or company-wide default)  
**Attributes:**
- Day of week (enum): MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY
- Applicable date range (from date, to date, or null for always)

**Business Rules:**
- Multiple days can be configured as weekly off
- Weekly off overrides working-day assumptions
- When leave falls on a weekly off, it doesn't consume leave balance (unless company policy says otherwise)
- Weekly off is evaluated in company timezone
- Different weeks can have different weekly offs (e.g., rotating shifts)

### 1.4 Holiday Calendar Assignment

**Assignment Levels (in precedence order):**
1. **Employee-Level:** Specific employee assigned to a specific calendar
2. **Department-Level:** All employees in a department assigned to a calendar
3. **Location-Level:** All employees in a location assigned to a calendar
4. **Company-Level:** Default calendar for employees without explicit assignment

**Business Rules:**
- Higher-precedence assignments override lower-precedence
- If multiple calendars could apply, system must have deterministic tie-break rule (e.g., employee > department > location > company)
- Assignment can have an effective date range
- Changing an employee's calendar assignment does not retroactively affect approved leave

### 1.5 Holiday Identification and Display

**Employee Capabilities:**
- View company holiday calendar for current and future years
- View upcoming holidays (next 90 days)
- See which holidays are mandatory vs. optional
- Download holiday calendar (CSV/XLSX)
- See daily dashboard widget showing next holiday

**HR/Manager Capabilities:**
- View department/team holidays
- View employee-specific holidays (considering assignments)
- Track holiday calendar changes (version history)

### 1.6 Calendar Lifecycle

**Workflow:**
1. HR creates calendar in DRAFT state
2. HR adds holidays and weekly offs
3. HR publishes calendar (becomes immutable)
4. Calendar becomes effective on specified date
5. Employees' leave calculations use this calendar
6. Calendar transitions to ARCHIVED when new calendar for next year is published

**Validation:**
- Cannot delete published or archived calendars
- Can archive only if a newer calendar is published
- Cannot have overlapping active calendars for same employee

### 1.7 Holiday Import/Export

**Import (CSV/XLSX):**
- HR uploads file with columns: Date, Holiday Name, Type (Mandatory/Optional), Description
- System validates:
  - Dates are in valid format and not in the past
  - No duplicates in file
  - No conflicts with existing holidays
- Shows preview before confirmation
- Creates holidays in a new DRAFT calendar

**Export:**
- CSV format: Date, Holiday Name, Type, Description, Calendar Name
- XLSX format: Above plus formatting and multiple calendar sheets

### 1.8 Calendar Versioning for History

**Requirement:** Preserve historical holiday definitions  
**Mechanism:**
- Each published calendar is immutable
- Holiday records retain effective_date and expiry_date
- When recalculating historical leave, use calendar applicable at that time
- When viewing historical approval, show which calendar was used

---

## 2. Configurable Leave Policy Engine (Phase 2)

### 2.1 Custom Leave Types

**Current:** 4 fixed types (CASUAL, SICK, EARNED, UNPAID)  
**Enhancement:** Custom leave types per company

**Entity:** Leave Type  
**Attributes:**
- Leave type code (e.g., "CASUAL", "SICK", "CL", "SL", "EL", "UL", "LWP", "CTO", "CO")
- Display name (e.g., "Casual Leave", "Sick Leave")
- Leave type category: PAID, UNPAID, COMPENSATORY
- Company ID (FK; global types shared by all companies)
- Active flag
- Created by, updated by (audit)

**Business Rules:**
- Global types are created by SUPER_ADMIN and available to all companies
- Companies cannot create custom types (design decision for 1.2)
- Cannot delete active leave types (mark inactive instead)
- Deactivating a leave type does not remove balances; existing balances remain valid

### 2.2 Leave Policy Structure

**Entity:** Leave Policy  
**Attributes:**
- Policy ID (UUID)
- Company ID (FK)
- Leave type ID (FK)
- Policy name (e.g., "2026 Casual Leave Policy")
- Policy version (INT; starts at 1)
- Status: DRAFT, PUBLISHED, SUPERSEDED, ARCHIVED
- Effective date (DATE when policy takes effect)
- Superseded date (DATE when policy is replaced; nullable)
- Annual allocation (NUMERIC(7,2); days)
- Monthly accrual (NUMERIC(7,2); days; nullable)
- Quarterly accrual (NUMERIC(7,2); days; nullable)
- Annual accrual (NUMERIC(7,2); days; nullable)
- Carry-forward limit (NUMERIC(7,2); days carried to next year)
- Carry-forward expiry months (INT; months before carryover expires; 0 = no expiry)
- Allow negative balance (BOOLEAN)
- Half-day configuration (NUMERIC(2,1); e.g., 0.5)
- Probation period days (INT; days from joining before policy applies; 0 = immediate)
- Probation leave allowance (NUMERIC(7,2); reduced allocation during probation; nullable)
- Maximum accumulation limit (NUMERIC(7,2); cap on total balance; nullable)
- Sandwich leave enabled (BOOLEAN; allow leave between holidays and weekends)
- Supporting documents required (BOOLEAN)
- Encashment eligible (BOOLEAN; track eligibility; payroll integration not in scope)
- Eligibility criteria (JSON; employee/department/location filters)
- Policy creator, last modifier (audit)
- Effective from, effective to, created_at, updated_at (timestamps)

**Business Rules:**
- Once PUBLISHED, policy is immutable
- Changes to published policy create new version with new effective date
- Cannot supersede a policy before its effective date
- Effective dates must not overlap for same (company, leave_type) tuple (or override rule defined)
- Policy must specify at least one of: annual_allocation, monthly_accrual, quarterly_accrual

### 2.3 Policy Lifecycle

**Statuses:**

| Status | Mutable | Can Assign to Employees | Visible in UI |
|--------|---------|------------------------|---------------|
| DRAFT | Yes | No | HR only |
| PUBLISHED | No | Yes | All |
| SUPERSEDED | No | No (but active assignments remain) | All |
| ARCHIVED | No | No | HR only |

**Transitions:**
- DRAFT → PUBLISHED (creates immutable snapshot)
- PUBLISHED → SUPERSEDED (when new version published)
- ANY → ARCHIVED (cleanup only)

### 2.4 Employee-Policy Assignment

**Entity:** Leave Policy Assignment  
**Attributes:**
- Assignment ID (UUID)
- Employee ID (FK)
- Leave type (reference or ID)
- Policy ID (FK)
- Effective from (DATE)
- Effective to (DATE; nullable = indefinite)
- Assigned by (audit)
- Created at (audit)

**Business Rules:**
- One policy per (employee, leave_type, effective_period) tuple
- Multiple policies can apply simultaneously to different leave types
- When leave request is submitted, applicable policy is determined by effective date
- Cannot assign DRAFT or ARCHIVED policies
- Cannot assign policy to employee for future effective date if policy isn't published yet
- System can auto-assign default policy at employee hire date
- Assigning policy does not change existing balances

### 2.5 Leave Balance Engine

**Balance Calculation:**
```
Current Balance = SUM(delta_days) 
  WHERE employee_id = X 
  AND leave_type = Y 
  AND effective_at <= NOW 
  AND (expires_at IS NULL OR expires_at > NOW)
  AND NOT expired_by_policy
```

**Transaction Types (Immutable Ledger):**

| Type | Sign | Trigger | Idempotent | Required Fields |
|------|------|---------|-----------|-----------------|
| ALLOCATION | + | Annual leave grant | Yes | amount, effective_at, leave_request_id (null) |
| ACCRUAL | + | Scheduled accrual (monthly/quarterly) | No | amount, effective_at, accrual_period |
| CONSUMPTION | - | Leave approved | Yes | amount, leave_request_id |
| RESTORATION | + | Approved leave cancelled | Yes | amount, leave_request_id |
| CARRY_FORWARD | + | Carryover at year-end | Yes | amount, from_year, to_year |
| EXPIRY | - | Carryover expires | Yes | amount, expires_at |
| MANUAL_ADJUSTMENT | ± | HR adjustment | No | amount, actor_id, reason (mandatory) |
| COMPENSATORY_CREDIT | + | Compensatory off accrual | Yes | amount, reason |

**Rules:**
- ALL ledger entries are IMMUTABLE (no updates/deletes)
- Use exact NUMERIC(8,2) precision; NO floating-point
- Each leave request creates at most one CONSUMPTION entry (prevent double-deduction)
- Cancelled leave creates RESTORATION entry with opposite sign (prevent balance corruption)
- Accrual entries must include accrual_period to prevent duplicate credits in retry scenarios
- Idempotent entries use unique constraint on (employee_id, leave_type, effective_at, transaction_type, leave_request_id)

### 2.6 Accrual Processing Engine

**Scheduled Accrual (Idempotent Implementation):**

**Trigger:** Scheduled job (daily/monthly)  
**Process:**
1. Query employees where policy.monthly_accrual > 0 and effective_from <= today
2. For each employee and applicable leave type:
   - Check if accrual already processed for (employee, leave_type, month) via idempotence key
   - Calculate accrual amount based on policy and joining date (pro-rata for new joiners)
   - Create ACCRUAL ledger entry with idempotence key
   - Publish event to audit trail
3. Handle failures:
   - If job crashes, re-running should not double-credit
   - If job partially completes, re-run recovers missed employees
   - Auditable log of which employees were processed

**Pro-Rata Calculation (New Joiners):**
```
pro_rata_amount = monthly_accrual * (days_worked_in_month / days_in_month)
```

**Probation Period:**
- If employee is in probation and probation_leave_allowance is set, use that instead
- Otherwise, skip accrual until probation ends

**Missing Accrual Recovery:**
- Job runs daily/monthly; if skipped, next run should cover missed periods
- Example: Job didn't run for July; August run should catch up

### 2.7 Carry-Forward Processing

**Annual Carry-Forward (Year-End):**
1. Determine end-of-year date (e.g., March 31 for Indian fiscal year)
2. For each employee and leave type:
   - Calculate closing balance using policy effective as of year-end
   - Calculate carryover = MIN(closing_balance, carry_forward_limit)
   - Create CARRY_FORWARD entry with effective_at = year-start + 1
   - Create EXPIRY entry for carryover with expires_at = expiry_months from carryover date
3. Reset annual allocation for new year (if policy specifies)

**Example:**
- Closing balance on 2026-03-31: 8 days
- Carry-forward limit: 5 days
- Carryover: 5 days transferred to 2026-04-01
- These 5 days expire on 2027-03-31 (12 months later)

### 2.8 Historical Policy Compatibility

**Migration Strategy:**
- Existing leave policies become "Legacy 1.0 Policy" (ARCHIVED status)
- Create default published policies for all companies matching legacy settings
- All existing leave requests remain unchanged
- Accrual processing starts from effective date of new policy (not retroactive)
- Existing balances are preserved via opening ALLOCATION entry

**Data Backfill:**
- For each company, for each active leave type:
  - Create ARCHIVED "Legacy" policy with existing settings
  - Create PUBLISHED default policy with identical settings and effective_from = release_date
  - Create opening ALLOCATION entry = current balance for all employees
  - Reconciliation: pre-migration balance must equal post-migration balance

---

## 3. Attendance Policy Management (Phase 3)

### 3.1 Attendance Policy Entity

**Entity:** Attendance Policy  
**Attributes:**
- Policy ID (UUID)
- Company ID (FK)
- Policy name (e.g., "2026 Standard Hours")
- Status: DRAFT, PUBLISHED, SUPERSEDED, ARCHIVED
- Effective from, effective to (DATE range)
- Working day start time (TIME in company timezone)
- Working day end time (TIME in company timezone)
- Minimum hours for full day (INT; minutes)
- Minimum hours for half-day (INT; minutes; must be < full-day)
- Late grace period (INT; minutes; e.g., 15 min grace for arrival)
- Early departure grace period (INT; minutes)
- Weekly offs (array of day-of-week)
- Flexible working hours (BOOLEAN)
- Overnight shift support (BOOLEAN)
- Policy creator, modifier (audit)
- Version (INT)

**Business Rules:**
- One active policy per company (can have versioned history)
- Policy is company-wide (not department-specific for 1.2)
- Published policies are immutable
- Changes create new version with new effective date
- Cannot assign policies to individual employees (applies to all)

### 3.2 Shift Configuration (Future Scope; Design Only)

**NOT implemented in 1.2, but designed for extensibility:**

**Entity:** Shift  
**Attributes:**
- Shift ID, company ID, name
- Start time, end time (across date boundary if overnight)
- Working days per week
- Assignment to employees or departments (many-to-many)

**Note:** 1.2 uses single company-wide shift; shift support deferred to 1.3+.

### 3.3 Attendance Status Calculation

**Status Enum (Enhanced):**
- `PRESENT` — Employee worked required minimum hours
- `ABSENT` — Employee did not check in or checked in but worked < grace period
- `HALF_DAY` — Employee worked between (grace_period + 1) and < full_day_minimum
- `LATE` — Employee checked in after grace period but worked full hours
- `ON_LEAVE` — Approved leave on this date (checked via leave_requests table)
- `HOLIDAY` — Mandatory or optional holiday (checked via holiday_calendar)
- `WEEKLY_OFF` — Configured weekly off (checked via policy or calendar)
- `ON_DUTY` — Employee approved for work outside office (not auto-granted; requires regularization approval)
- `WORK_FROM_HOME` — Employee approved to work remote (not auto-granted; requires regularization approval)
- `PENDING_REGULARIZATION` — Regularization request submitted but not approved

**Calculation Algorithm:**
```
Given: attendance_date, employee_id, company_id, check_in_time, check_out_time

1. Determine applicable attendance policy (by effective_date)
2. Determine applicable holiday calendar
3. Check holiday_calendar:
   IF attendance_date is mandatory_holiday RETURN HOLIDAY
4. Check leave_requests:
   IF full-day approved leave RETURN ON_LEAVE
   IF half-day approved leave:
       IF morning_half RETURN ON_LEAVE (or status_for_afternoon)
       IF afternoon_half RETURN ON_LEAVE (or status_for_morning)
5. Check weekly_offs (from policy or calendar):
   IF day_of_week in weekly_offs RETURN WEEKLY_OFF
6. Check regularization_requests:
   IF pending_regularization RETURN PENDING_REGULARIZATION
   IF approved_wfh RETURN WORK_FROM_HOME
   IF approved_on_duty RETURN ON_DUTY
7. If no check-in:
   RETURN ABSENT
8. Calculate working minutes = checkout_time - checkin_time
9. Apply grace periods:
   actual_start = checkin_time + late_grace_period
   actual_end = checkout_time - early_grace_period
   IF actual_end < actual_start: working_minutes = 0
10. Compare working_minutes to minimums:
    IF working_minutes >= full_day_minimum RETURN PRESENT
    IF working_minutes >= half_day_minimum RETURN HALF_DAY
    IF working_minutes >= grace_period RETURN LATE
    RETURN ABSENT
```

**Key Points:**
- Use company timezone for date boundaries
- Holiday takes precedence over leave (if both exist, holiday status)
- Weekly off takes precedence over working-hours calculation
- Regularization pending status indicates unresolved correction
- Recalculation is deterministic: given same inputs, always same output

### 3.4 Attendance Policy Versioning

**Workflow:**
1. HR creates policy in DRAFT state
2. HR configures working hours, grace periods, etc.
3. HR publishes policy (becomes immutable)
4. Policy becomes effective on specified date
5. All attendance on effective_date onwards uses this policy
6. Creating new policy for next year creates new version
7. When new version is published, previous version transitions to SUPERSEDED

**Validation:**
- Cannot have overlapping effective date ranges
- Effective dates must be before or equal to policy publication date
- Cannot delete published policies

### 3.5 Attendance Calculation Consistency

**Requirement:** Deterministic, audit-able status calculation

**Implementation:**
- Store calculated status in `attendance.status` column
- Status is recalculated on demand (not cached permanently)
- Recalculation is triggered by:
  - Holiday calendar changes (if future-dated)
  - Attendance policy changes (for future dates only; historical unchanged)
  - Leave request approval/cancellation
  - Regularization approval/rejection
- Immutable `attendance_history` table stores every status change with timestamp and actor

---

## 4. Attendance Regularization (Phase 4)

### 4.1 Regularization Request Types

**Supported Correction Types:**
- `MISSED_CHECK_IN` — Employee forgot to check in
- `MISSED_CHECK_OUT` — Employee forgot to check out
- `INCORRECT_CHECK_IN` — Recorded check-in time is wrong
- `INCORRECT_CHECK_OUT` — Recorded check-out time is wrong
- `INCORRECT_ABSENCE` — System marked as absent but employee was present
- `WORK_FROM_HOME` — Employee worked remotely (not automatically credited)
- `ON_DUTY` — Employee was on external assignment or client visit
- `TECHNICAL_ISSUE` — System malfunction or data loss
- `OTHER` — Miscellaneous reason (requires detailed comment)

**Entity:** Regularization Request  
**Attributes:**
- Request ID (UUID)
- Company ID, employee ID (FKs)
- Attendance date (DATE; which day is being corrected)
- Correction type (enum above)
- Current status (PENDING, APPROVED, REJECTED, WITHDRAWN)
- Original attendance data (copied at submission time)
- Proposed corrections (new check-in, check-out times, or status)
- Mandatory reason/comment (TEXT; employee explanation)
- Submitted by (employee only), submitted at
- Approved/rejected by (manager or HR)
- Approval reason (optional; required if rejected)
- Approval/rejection timestamp
- Submission deadline enforcement (not submitted after cutoff_date + days_allowed)
- Monthly request limit (not exceeded quota)
- Request version (for audit trail of edits before submission)

**Business Rules:**
- Only employee can submit regularization for own attendance
- Manager can submit on behalf of direct report (if permitted)
- HR can submit on behalf of anyone (with reason)
- HR can override manager rejection (with justification)
- Cannot submit for dates more than N days in the past (e.g., 30 days)
- Cannot withdraw after approval
- Cannot edit after submission (creates new request instead)

### 4.2 Employee Submission Workflow

**Capability:** Self-service correction submission

**Steps:**
1. Employee selects attendance date from past calendar
2. System shows current status (check-in, check-out, calculated status)
3. Employee selects correction type
4. Employee proposes corrected values:
   - For missed check-in: provide estimated time
   - For missed check-out: provide estimated time
   - For WFH/on-duty: no time correction needed
5. Employee provides mandatory reason (e.g., "System was down", "Badge not registered")
6. System validates:
   - Within submission deadline (e.g., 30 days)
   - Not exceeding monthly limit (e.g., 5 requests/month)
   - Reason is not empty
   - Proposed times are within reasonable range (e.g., not before 00:00, not after 23:59)
7. Employee submits request (creates PENDING record)
8. System notifies assigned manager

**Employee Capabilities After Submission:**
- View pending request status
- View approval/rejection history
- Withdraw pending request (optional; if not approved yet)
- Cannot edit submitted request (must withdraw and resubmit)

### 4.3 Manager Approval Workflow

**Capability:** Approve direct report regularization requests

**Flow:**
1. Manager receives notification of pending requests
2. Manager can filter by:
   - Direct report employee
   - Date range
   - Request status
3. For each request, manager reviews:
   - Original attendance (check-in, check-out, calculated status)
   - Proposed correction
   - Employee reason
4. Manager can:
   - Approve (if reasonable)
   - Reject (must provide reason; e.g., "No evidence of work")
   - Forward to HR for review
5. After approval/rejection, employee is notified
6. Approved regularization triggers attendance recalculation

**Manager Constraints:**
- Cannot approve own requests (self-approval prevented)
- Cannot approve for employees not in direct-report list
- Cannot override HR rejection (HR has final authority)

### 4.4 HR/Admin Override and Review

**Capability:** Administrative approval, override, and correction

**HR Capabilities:**
- View all regularization requests (company-wide or global)
- Approve any pending request (even if manager rejected)
- Reject any request with mandatory justification
- Provide HR override reason (audit trail)
- Bulk approve similar requests (e.g., all "TECHNICAL_ISSUE" on a date)
- Create regularization requests on behalf of employees (with reason)
- View dashboard of pending requests, approval rates, common rejection reasons

**Configuration:**
- Submission deadline: days after attendance date (e.g., 30)
- Monthly limit per employee: number of requests allowed (e.g., 5)
- Automatic approval threshold: requests within X days and without pattern (optional)
- Eligible correction types (can restrict types available to employees)

### 4.5 Audit and Approval History

**Immutable Records:**
- Original regularization request snapshot
- Each approval/rejection decision with timestamp and actor
- Final calculated attendance status after approval
- Changes to leave requests that might have been affected

**Visibility:**
- Employee sees own requests and decisions
- Manager sees direct-report requests and decisions
- HR/Admin see all requests and decisions
- Super Admin cannot see any (tenant-scoped)

---

## 5. Reporting Integration (Phase 5)

### 5.1 Holiday-Aware Leave Reporting

**Enhancements to Existing Exports:**
- Leave balance reports now show:
  - Holidays applied during leave period (reduce leave days)
  - Leave days after holiday adjustment
  - Accrual and consumption sourced to policies
- Leave history shows which holiday calendar was applied
- Policy version shown for each leave request

### 5.2 Attendance Reporting with Policies

**New Attendance Reports:**
- Daily attendance with status (PRESENT, ABSENT, LATE, HALF_DAY, etc.)
- Working hours vs. policy minimum
- Late arrival frequency
- Policy applicability date shown
- Holiday calendar used for status calculation

### 5.3 Policy Configuration Audit

**Audit Reports (HR/Admin only):**
- Policy version history (created, published, superseded dates)
- Policy changes (what changed from version to version)
- Employee policy assignments (who is using which policy)
- Effective policy at a past date (for historical leave verification)

---

## 6. Cross-Module Integration

### 6.1 Holiday-Leave Interaction

**When leave is applied:**
- Check if leave period overlaps holidays
- If yes, subtract mandatory holidays from leave duration
- Example: Request 5 days leave (Mon-Fri), but Tuesday is holiday → consume 4 days leave

**When leave is approved:**
- Create CONSUMPTION entry with adjusted days

**When holiday calendar changes:**
- If future-dated change, recalculate affected leave balances (optional; design decision)
- If historical change, preserve existing approved leave unchanged (audit integrity)

### 6.2 Policy-Attendance Interaction

**When attendance is recorded:**
- Determine applicable policy by effective date
- Calculate status using policy (working hours, grace periods, minimums)
- Store calculated status

**When attendance policy changes:**
- Do NOT retroactively recalculate past attendance (backward-compatibility rule)
- Only new attendance uses new policy

**When policy transitions (e.g., PUBLISHED → SUPERSEDED):**
- Running attendance uses new policy
- Historical attendance unaffected

### 6.3 Leave-Attendance Interaction

**When leave is approved:**
- Find attendance records for leave dates
- Update status to ON_LEAVE (if not already overridden by holiday, weekly off)

**When leave is cancelled:**
- Revert attendance status to calculated value (may become ABSENT, PRESENT, etc.)

**When attendance is corrected:**
- Recalculate leave impact (if status became ON_DUTY or WFH, may affect leave consumption)
- Update leave balance if needed

---

## 7. Data Model Assumptions

### 7.1 Existing Data Assumptions

**Companies:** No changes required; existing timezone field is sufficient.

**Employees:** No changes required; joining_date field enables pro-rata calculations.

**Leave Requests:** Existing data unchanged; new policy_version field added (FK to policy).

**Attendance:** Existing data unchanged; new policy_version field added (FK to policy).

**Leave Balance Entries:** Existing ledger extended to support accrual entries and policy versioning.

### 7.2 New Entities Required

1. Holiday Calendar
2. Holiday
3. Weekly Off Configuration
4. Leave Policy (enhanced; versioned)
5. Leave Type (new; supports custom types)
6. Leave Policy Assignment
7. Attendance Policy (versioned)
8. Regularization Request
9. Regularization History (audit)
10. Policy Version History (audit trail)

---

## 8. Business Rules Summary

### 8.1 Holiday Calendar Rules

- One active calendar per company per year
- Holidays in PUBLISHED calendar are immutable
- Employee-specific assignments override company defaults
- Holidays reduce leave balance when leave period includes holiday
- Weekly offs do not consume leave balance

### 8.2 Leave Policy Rules

- One published policy per (company, leave_type) pair
- Policies are versioned with effective dates
- Existing balances preserved when new policy becomes effective
- Pro-rata allocation for new joiners
- Annual allocation at policy effective date
- Accrual on a fixed schedule (monthly/quarterly)
- Carry-forward limited and time-bound
- Probation period can restrict access

### 8.3 Attendance Policy Rules

- One policy per company
- Deterministic status calculation based on policy
- Grace periods reduce working hours requirement
- Weekly offs skip attendance recording
- Holidays are pre-holidays; skip attendance recording
- Leave pre-takes effect; skip attendance recording
- Cannot retroactively recalculate past attendance

### 8.4 Regularization Rules

- Employees can submit for past attendance (within deadline)
- Managers approve direct reports
- HR can override and approve any request
- Approved requests update attendance status
- Monthly and submission deadline limits enforced
- Mandatory reason required for all submissions and rejections

---

## 9. Missing Scope (Out of 1.2)

**Explicitly Deferred:**
- Subscription plans and feature entitlements
- Payment integration and billing
- Payroll processing and leave encashment
- Biometric device integration
- Compensation tracking
- Performance management
- Shift-based assignment (designed but not implemented)
- Department-specific policies (designed but not implemented)
- API webhooks for third-party integrations
- Multi-language support for holiday names
- Bulk leave application

---

## 10. Ambiguous Requirements Requiring Product Decisions

**Decision 1: Holiday Calendar Scope**
- Q: Can departments within same company have different holidays?
- Current Design: No; all employees see company calendar plus employee-specific overrides
- **Decision Needed:** Confirm scope

**Decision 2: Attendance Policy Scope**
- Q: Can specific employee or department have different working hours?
- Current Design: No; all employees in company follow company policy
- **Decision Needed:** Confirm scope (affects future shift support)

**Decision 3: Leave Policy Eligibility**
- Q: Can policies be restricted to specific departments or employee categories?
- Current Design: No; policies apply company-wide
- **Decision Needed:** Confirm scope

**Decision 4: Automatic Policy Application**
- Q: Should new leave policies auto-apply to new employees or require manual assignment?
- Current Design: Auto-apply default policy at hire date
- **Decision Needed:** Confirm scope

**Decision 5: Historical Accrual**
- Q: If accrual processing was not done in Release 1.1, should Release 1.2 backfill missed accruals?
- Current Design: No; use opening allocation entry to reconcile
- **Decision Needed:** Confirm scope

**Decision 6: Optional Holiday Selection**
- Q: Can employees choose optional holidays or are they granted automatically?
- Current Design: Optional holidays do not automatically grant leave; employee must apply and policy must permit
- **Decision Needed:** Confirm scope

**Decision 7: Regularization Auto-Approval**
- Q: Should certain regularization requests (e.g., technical issues on known outage date) auto-approve?
- Current Design: No; manual approval required
- **Decision Needed:** Confirm scope

---

**Document prepared by:** Copilot Principal Software Architect  
**Next Step:** Approval of requirements before Technical Design begins
