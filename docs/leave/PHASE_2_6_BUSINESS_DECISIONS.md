# GAP 4 Phase 2.6 - Business Decision Closure

**Status:** Approved by the product owner; all options D01-D12 are accepted
subject to the clarifications in the approved register below.
**Scope:** Phase 2.6 policy lifecycle, eligibility/reconciliation review
safeguards, documentation corrections, and verification only. Automatic
allocation, scheduler implementation, reconciliation apply, production-data
access, merge, and deployment remain unauthorized.

## 1. Evidence and decision method

This closure reconciles the complete Phase 1, Phase 2, Phase 2.1, Phase 2.2,
Phase 2.3, Boot 4 migration, test-transport, and current-readiness reports.
The branch audit verified that the Phase 1/2 source and migrations are
preserved in backend `main`; the remaining items below are incomplete business
rules or control paths, not missing feature commits.

### Previously settled rules - not reopened

The Phase 1 report was approved before Phase 2 work proceeded. The
implementation and reports consistently preserve these choices; this
document does not ask the owner to approve them again:

- The existing immutable leave ledger remains the sole balance source.
- Policy effective dates are inclusive company-local dates. Employment
  eligibility intervals are `[effective_from, effective_to)`: start is
  eligible and end is the first ineligible date.
- Calendar/custom policy years use actual day counts, including leap years;
  invalid custom start days clamp to the month's last day. Annual, quarterly,
  and monthly accrual periods partition the policy year.
- Periodic credits use rounded cumulative entitlement less entitlement
  already credited. Leave consumption is not previously-earned entitlement.
- Waiting and probation days begin on joining; the later completion date
  (`max(waiting, probation)`) is used, not their sum. Reactivation starts
  eligibility on the effective reactivation date and does not back-credit an
  inactive interval or restart initial waiting. Account suspension is not an
  employment-status change.
- `UNPAID` leave type receives no paid leave credits. Whether approved paid or
  unpaid leave accrues is a versioned policy setting; migration defaults are
  accrue during paid leave and do not accrue during unpaid leave.
- Public/company holidays remain calendar events and do not debit the paid
  leave ledger. Floating/optional entitlements are separate and only prorate
  when the company policy explicitly says to do so.
- Existing ledger rows and leave requests are preserved; historic employment
  intervals are not inferred from current employee/account state.

Phase 2.1/2.2 later list probation/reactivation as decisions still requiring
approval. That conflicts with the approved Phase 1 rule above, but no source
or test conflict was found. To avoid reopening an approved rule, the Phase 1
decision remains authoritative. Correct the later report wording if the
owner's approval record says otherwise.

### Current security baseline

The latest readiness audit verified Boot 4.2.1, Java 21, zero
Dependency-Check matches across 176 dependencies, both production and test
runtime scan scopes, the CVSS 7.0 failure threshold, real PostgreSQL
integration tests, and PostgreSQL 15/17 CI. Historical Phase 2.1/2.2
vulnerability counts are superseded. No dependency/framework remediation is
proposed here; retain the existing CI gates and run them normally for future
code changes.

## 2. Unresolved decisions

The options and examples below describe consequences; they are not current
system behavior unless explicitly identified as such.

### D01 - Carry-forward consumption ordering

**Requirement:** Determine which source lot is consumed first so expiry and
remaining entitlement are reproducible.

**Current implementation:** Tracked debits are allocated earliest expiry
first, then earliest effective time/entry ID (FEFO-like). The Phase 2.1/2.2
reports say this choice is not approved.

**Options:**

- **A. FEFO (recommended):** consume earliest-expiring lot first, then oldest
  source. Advantage: preserves later-expiring entitlement. Disadvantage:
  expiry policy and source-lot accuracy must be reliable.
- **B. FIFO:** consume oldest source first. Advantage: simple and familiar.
  Disadvantage: an older non-expiring/current-year lot can be used before a
  carried lot that expires sooner.
- **C. Proportional depletion:** debit all eligible lots proportionally.
  Advantage: spreads usage. Disadvantage: complex, harder to explain, and
  creates fractional provenance across many lots.
- **D. Newest-first:** consume newest source first. Advantage: preserves
  older balances. Disadvantage: can cause older lots to expire unused.

**Example:** An employee has 4 carried days expiring March 31 and 8 current
year days. A 3-day leave in March consumes 3 carried days under FEFO, but 3
current-year days under FIFO.

**Recommendation:** A, FEFO, with source lot and expiry shown in the ledger.
**Existing-balance impact:** No historic row changes. It affects future
consumption attribution and which unconsumed days expire.
**Phase effect:** Blocks acceptance of Phase 3 carry-forward/expiry execution;
does not block a periodic-accrual-only test harness.

### D02 - Carry-forward expiry anchor and date boundary

**Requirement:** Define expiry date calculation, time zone, and whether the
expiry date itself remains usable.

**Current implementation:** Expiry months are measured from carry-forward
date in the company zone. The expiry instant is start-of-day after applying
the configured month offset; tracked expired amounts are excluded from
available balance at that boundary. Zero months means no expiry. Month-end
arithmetic uses Java `LocalDate.plusMonths` clamping (for example, January 31
plus one month resolves to February's last day).

**Options:**

- **A. Current strict boundary (recommended):** the lot is usable through the
  day before the expiry date and expires at local midnight at the start of
  that date. Advantage: aligns balance availability with the expiry instant
  already stored. Disadvantage: employees cannot use it during the named
  expiry date.
- **B. End-of-day boundary:** usable through the whole expiry date; expire at
  the next local midnight. Advantage: matches common "valid through" wording.
  Disadvantage: requires changing the current comparison and explaining the
  date as inclusive.
- **C. No expiry:** all carried balances persist until consumed or adjusted.
  Advantage: avoids date disputes. Disadvantage: may conflict with approved
  policy limits and increases long-lived liability.

**Example:** A lot carried on January 1 with a 3-month expiry has a boundary
of April 1. Under A it is unavailable on April 1; under B it is available
through April 1.

**Recommendation:** A, unless company policy text explicitly promises
"through the expiry date"; in that case choose B consistently. Keep zero
months as no expiry.
**Existing-balance impact:** Does not rewrite old transactions, but changes
the day an unconsumed tracked lot becomes unavailable and receives its expiry
transaction.
**Phase effect:** Blocks expiry-worker acceptance and production enablement;
not the core accrual calculation.

### D03 - Maximum balance and excess earned entitlement

**Requirement:** Decide whether entitlement that exceeds the maximum balance
is forfeited, deferred, or allowed to exceed the cap.

**Current implementation:** Credit is clipped to remaining balance capacity.
The difference between earned and posted is retained in operation metadata,
but is not queued for future credit. A policy decrease does not directly
claw back a balance already credited.

**Options:**

- **A. Hard cap with forfeiture (recommended only when policy explicitly
  states forfeiture):** do not post or defer the excess. Advantage: simple
  balance and cap invariants. Disadvantage: employees may lose earned
  entitlement.
- **B. Defer excess:** store an auditable entitlement backlog and release it
  when balance capacity becomes available. Advantage: preserves earned
  entitlement. Disadvantage: needs a new source/provenance model, ordering,
  expiry, and interactions with future accrual.
- **C. Allow above-cap balances:** credit all earned entitlement, treating
  maximum as advisory. Advantage: no entitlement is withheld. Disadvantage:
  contradicts configured cap and can create unbounded liabilities.

**Example:** An employee has 29.5 days, a 30-day cap, and earns 2 days.
Option A posts 0.5 and forfeits 1.5; B posts 0.5 and queues 1.5; C posts 2.

**Recommendation:** A only where the company's written policy says the cap
limits/forfeits additional accrual. Otherwise select B and implement a
tracked backlog before enabling that policy. Never delete or reduce an
existing balance merely because a later cap is lower.
**Existing-balance impact:** Current balances remain unchanged. A lower
maximum affects future credits only; any over-cap historical balance remains
available pending an authorized policy adjustment.
**Phase effect:** Blocks core Phase 3 credit semantics until chosen.

### D04 - Midyear policy entitlement increases and decreases

**Requirement:** Specify how an effective-dated policy change affects
entitlement already earned/credited in the current policy year.

**Current implementation:** A version change splits eligible days at the
effective boundary. New entitlement rates apply prospectively to eligible
days under the new version. The calculator flags when a computed target would
be below entitlement already earned; no automatic clawback is performed.

**Options:**

- **A. Prospective rate change, no clawback (recommended):** increased or
  decreased rate applies from the new effective date; already credited leave
  remains. Advantage: preserves approved transactions and clear audit
  history. Disadvantage: final-year entitlement can exceed a newly reduced
  annual target.
- **B. Recalculate the entire policy year:** issue an authorized positive or
  negative adjustment against the new annual rate. Advantage: reconciles to
  one annual target. Disadvantage: negative adjustments can affect already
  approved/used leave and require employee notice and authorization.
- **C. Apply the new rate only next policy year:** simplest year accounting.
  Advantage: no midyear split. Disadvantage: delays approved changes.

**Example:** Annual entitlement changes from 24 to 18 on July 1. Option A
keeps January-June earned/credited amounts and accrues the lower rate only
after July 1; B recomputes the whole year to 18; C retains 24 for the
remainder of this year.

**Recommendation:** A. Preserve all prior credits/consumption; route any
retroactive correction or negative adjustment through a separately
authorized reconciliation.
**Existing-balance impact:** No historical transactions are changed by an
effective-date update. An approved reconciliation may add a compensating
ledger transaction but must not delete rows or claw back silently.
**Phase effect:** Blocks policy-transition correctness tests until approved;
does not block isolated calculation work for one unchanged version.

### D05 - Changing the policy-year boundary during a policy year

**Requirement:** Decide when a newly configured year start takes effect.

**Current implementation:** Policy-year boundary changes within a year are
flagged for reconciliation. They are not silently split or recalculated.

**Options:**

- **A. Defer to next policy-year start (recommended):** keep the current
  boundary through the year and use the new boundary at the next old-year
  boundary. Advantage: no partial-year denominator change. Disadvantage:
  delays the requested calendar change.
- **B. Create an explicitly reconciled transition stub:** end the old year
  on an approved date, create a short/long transition year, and calculate
  every interval with actual days. Advantage: change takes effect now.
  Disadvantage: requires a signed transition and explicit carry-forward/
  expiry treatment.
- **C. Recalculate prior periods:** most closely matches a new annual
  definition, but can create large negative or positive adjustments.

**Example:** A company changes from calendar year to April-March in
September. Option A keeps the existing year through December and starts the
April-March cycle at the next approved boundary; B creates a short
September-March transition year.

**Recommendation:** A by default; B only with a documented, authorized
transition plan. Do not use C automatically.
**Existing-balance impact:** Existing ledger rows remain unchanged; a
transition plan may require explicit carry-forward/expiry and reconciliation
entries.
**Phase effect:** Blocks only policies that change year rules midyear; not
the normal accrual scheduler for stable policies.

### D06 - Existing manual credits, historical balances, provenance, and
reconciliation approval

**Requirement:** Prevent duplicate credits while preserving legacy balances
whose original source/consumption lots are unknown.

**Current implementation:** V22/V23 do not infer employment or lot history.
Existing rows are preserved. `LeaveAccrualLedgerService` blocks automatic
credit for missing employment history, untracked entries, or manual
adjustments. `LeaveEntitlementPreviewService.dryRunReconciliation` is
read-only. There is no persisted approved-reconciliation state or authorized
apply workflow.

**Options:**

- **A. Preserve and block until reviewed (recommended):** leave all old rows
  unchanged, produce an employee/type-level dry run, keep ambiguous cohorts
  ineligible, and record only evidence-backed adjustment/source mappings.
  Use two-person approval for company-wide application. Advantage: safest
  audit trail and no inferred balances. Disadvantage: requires HR review and
  can delay accrual for unresolved employees.
- **B. Convert every current net balance to a synthetic opening lot:**
  requires an auditable conversion offset so the net balance is unchanged.
  Advantage: permits future lot-aware operations. Disadvantage: the age,
  expiry, manual origin, and prior consumption are unknown; a synthetic lot
  can misstate expiry.
- **C. Infer lots from transaction dates/requests:** Advantage: less manual
  review. Disadvantage: cannot reliably reconstruct allocation provenance and
  can expire or credit leave incorrectly.
- **D. Clear old balances and reallocate:** rejected. It destroys historical
  value and may affect approved leave.

**Example:** An employee has 7.5 days of old manual credits, 2 days of
consumption, and no lot allocation data. The net 5.5 days must not be
automatically treated as a fresh annual lot or credited again.

**Recommendation:** A. Keep the existing ledger net balance unchanged. Do
not infer provenance. Reconcile only from verified source records; keep an
employee/type blocked from automatic allocation until an authorized
reconciliation record is complete. Any opening adjustment must be additive,
idempotent, reasoned, and preserve the old ledger.
**Existing-balance impact:** No old value changes by default. Only explicitly
approved additive/compensating ledger transactions may alter the current
balance.
**Phase effect:** Does not block scheduler work against new, verified hires
in a disabled test environment. Blocks automatic allocation for existing
employees and all production rollout until the gate/apply workflow exists.

### D07 - Retrospective employment-history and joining-date correction

**Requirement:** Correct a wrong joining date or missing deactivation interval
without inferring history or silently rewriting prior ledger transactions.

**Current implementation:** Joining-date corrections require a reason and
write an immutable event. They do not reconstruct prior intervals or
recalculate old ledger rows. Employment intervals are explicit; authorized
adjustments are separate.

**Options:**

- **A. Forward-only correction:** use verified date from the correction
  onward and leave prior entitlement unchanged. Advantage: low risk.
  Disadvantage: can preserve an incorrect historical balance.
- **B. Evidence-backed retrospective correction with reconciliation
  (recommended):** record source/effective dates and actor, recompute a
  read-only delta, then post an authorized additive/negative adjustment
  without modifying old entries. Advantage: corrects history audibly.
  Disadvantage: requires evidence and review; approved leave/negative
  balances need special handling.
- **C. Infer intervals from current status/account history:** rejected;
  account state is not employment history and may produce false intervals.

**Example:** HR confirms an employee was active from June 1 although the
system recorded July 1. The system previews the extra eligible days; a
reviewer approves a separate credit rather than rewriting the old annual
allocation.

**Recommendation:** B. Require verified HR evidence, a reason, tenant-scoped
authorization, and an auditable correction transaction. Never infer.
**Existing-balance impact:** Historical values change only by approved
compensating transactions; approved leave requests remain intact.
**Phase effect:** Blocks retrospective adjustments for affected employees;
not general accrual for employees with complete history.

### D08 - Negative balance permission and limit

**Requirement:** Define whether and how a tenant can permit a negative
available balance.

**Current implementation:** A policy boolean can allow a negative result;
there is no general numeric limit or distinct approval workflow for
exceptions.

**Options:**

- **A. Never negative (recommended default):** reject any transaction below
  zero. Advantage: clear liability and payroll behavior. Disadvantage:
  exceptions require a correction or unpaid leave.
- **B. Policy-limited negative balance:** allow a configured numeric floor
  with role/audit controls. Advantage: supports approved advance leave.
  Disadvantage: needs per-employee exposure reporting and recovery rules.
- **C. Unlimited boolean opt-in:** current broad behavior. Advantage: simple.
  Disadvantage: unbounded liability and no approval cap.

**Example:** Employee has 1 available day and requests 3. Option A rejects
two days as paid leave; B permits only to a company-approved -2 floor; C
permits any deficit.

**Recommendation:** A by default. Permit B only when the policy sets a
numeric floor, explicit approver roles, employee-visible recovery terms, and
audit reason. Do not use C.
**Existing-balance impact:** Do not silently clamp an existing negative
balance. Report and resolve it through an approved adjustment.
**Phase effect:** Blocks production policies that allow negative leave until
the cap/approval mechanism is implemented; not periodic accrual calculation.

### D09 - Missed accrual periods and downtime recovery

**Requirement:** Specify how the worker catches up periods missed during
application/database downtime.

**Current implementation:** The ledger operation key is unique per policy
version/year/period and supports idempotent posting. No scheduler or missed
period loop invokes it.

**Options:**

- **A. Skip missed periods:** Advantage: easiest operationally. Disadvantage:
  loses earned entitlement and violates continuous policy application.
- **B. Process every due period chronologically (recommended):** use the
  policy version/effective dates and employment intervals that applied to
  each period; post each period idempotently; stop/flag on ambiguous history.
  Advantage: auditable, deterministic, recoverable. Disadvantage: bounded
  batches and a long backlog may take time.
- **C. Post only one current cumulative delta:** Advantage: fewer rows.
  Disadvantage: obscures period provenance and complicates version/expiry
  boundaries.

**Example:** A worker is offline for three monthly cycles. Under B, the
processor identifies each due month, recomputes cumulative rounded target
minus already-earned entitlement, and writes only missing operations. It
does not credit inactive dates or duplicate a retry.

**Recommendation:** B. Run expiry reconciliation before the next balance
mutation where due lots affect availability; isolate tenants and employees
with ambiguous history instead of silently skipping their amount.
**Existing-balance impact:** Only periods whose eligible entitlement was
earned and not already credited create new ledger entries. No historical
entries are rewritten.
**Phase effect:** Blocks worker recovery semantics; not API/schema work that
can be tested with no-credit fixtures.

### D10 - Company suspension and reactivation

**Requirement:** Decide whether tenant company status `INACTIVE` or
`ARCHIVED` changes employee leave entitlement.

**Current implementation:** `CompanyService.transition` records tenant
status and invalidates company tokens when status is not ACTIVE. Employee
employment history is separate. No leave scheduler exists, so company
status has no leave-accrual integration or documented business rule.

**Options:**

- **A. Tenant `INACTIVE` pauses processing but not entitlement; catch up on
  reactivation (recommended).** Advantage: an app/service suspension does
  not erase employee-earned leave. Disadvantage: reactivation may create a
  catch-up batch that requires operational review.
- **B. Pause entitlement while `INACTIVE`:** Advantage: prevents credits
  while the customer is suspended. Disadvantage: treats service billing/
  access as an employment event and may forfeit employee rights.
- **C. Continue processing while inactive:** Advantage: balances remain
  current. Disadvantage: conflicts with access suspension, support and
  operational controls.
- **Archive:** decide whether `ARCHIVED` is terminal. Recommendation: stop
  new accrual after the archived effective date, preserve all historic
  records, and require an explicit restore workflow before any future
  accrual.

**Example:** A company is `INACTIVE` for two months while all staff remain
employed. Under A, no job writes during suspension, but two months of valid
accrual are reconciled after reactivation; employee deactivation still
excludes that employee's inactive interval.

**Recommendation:** A for `INACTIVE`, with idempotent catch-up after
reactivation; `ARCHIVED` stops future accrual at its audited effective date.
Never conflate tenant access state, employee account suspension, and
employment status.
**Existing-balance impact:** Existing entries are unchanged. Only valid
unposted due periods are added after reactivation; no credits for inactive
employment intervals.
**Phase effect:** Blocks worker tenant-lifecycle behavior; not pure
calculation. Production must not enable until this behavior is explicit.

### D11 - Optional/floating holiday entitlement

**Requirement:** Define how optional/floating holidays differ from public
holiday calendar events.

**Current implementation:** V19 calendars/assignments exist, but GAP 4
contains no employee floating-holiday entitlement model. Public holidays
remain calendar events and do not debit leave balances. The original
requirement says prorate floating entitlement only when policy explicitly
requires it.

**Options:**

- **A. Calendar selection only:** employee selects from eligible optional
  events, with a company-defined selection limit; no leave ledger amount.
  Advantage: simple and matches many floating-holiday programs.
  Disadvantage: unused entitlement is not a monetary/day balance.
- **B. Separate floating-entitlement ledger (recommended if days are a
  contractual entitlement):** allocate a limited entitlement tied to
  calendar, year, employee group and expiry. Advantage: auditable and
  supports prorating/carry rules. Disadvantage: Phase 4 schema/API/UI work.
- **C. Convert floating days into ordinary paid leave balance:** Advantage:
  reuses existing balance UI. Disadvantage: loses calendar distinction and
  can incorrectly affect carry-forward, expiry and reports.

**Example:** A company offers 2 optional festival days from a list of 6.
Under A, the employee selects any 2 applicable calendar dates; under B,
the employee receives a separate 2-day floating entitlement with selected
dates debited from that entitlement.

**Recommendation:** B only when the policy defines a day entitlement;
otherwise A. Keep public holidays as non-ledger calendar events. Do not
prorate unless the company policy explicitly opts in.
**Existing-balance impact:** No paid leave balance changes. Optional
entitlement is a separate Phase 4 domain.
**Phase effect:** Deferred Phase 4; not a Phase 3 accrual blocker.

### D12 - Eligibility dimensions beyond department

**Requirement:** Decide whether automatic policies may depend on location,
job classification, or other groups not currently represented in the policy
version model.

**Current implementation:** Department eligibility is represented and
finalized immutably. Location/job dimensions are absent and are not inferred.

**Options:**

- **A. Department-only for the first release (recommended):** reject or
  exclude policies depending on unsupported dimensions. Advantage: uses
  verified tenant data. Disadvantage: some companies need manual grouping.
- **B. Add location/job attributes before policy activation:** Advantage:
  richer policy targeting. Disadvantage: schema/data migration and ownership/
  normalization decisions are required.
- **C. Explicit employee membership lists:** Advantage: avoids unreliable
  inferred fields. Disadvantage: ongoing assignment and audit burden.

**Example:** A company wants different accrual for field employees. Under A,
configure a department only if departments faithfully represent the group;
otherwise keep the policy disabled rather than guessing from job titles.

**Recommendation:** A for Phase 3; extend only after a real tenant
requirement and authoritative employee attributes are identified.
**Existing-balance impact:** None until a newly authorized eligibility
assignment changes future credits. Do not retroactively reclassify employees.
**Phase effect:** Non-blocking if department-only is accepted; blocks
policies requiring unsupported grouping.

## 3. Decisions requiring no new approval

- **Accrual-period boundaries:** calendar/custom year and period construction
  are already defined by Phase 1/2. D05 concerns only changing a year rule
  midyear.
- **Paid/unpaid eligibility:** the versioned flags control accrual during
  approved paid/unpaid leave; `UNPAID` leave type itself never receives paid
  credits. Keep this configurable by policy and preserve migration defaults.
- **Employee account suspension/reactivation:** account suspension does not
  change employment. Employee employment reactivation starts on its effective
  date without inactive-interval credits. D10 is specifically the separate
  tenant company lifecycle.
- **Public holidays:** continue as calendar events; never debit ordinary paid
  leave for a public/company holiday. D11 covers only optional/floating
  entitlement.
- **Historical records:** no deletion, inferred history, automatic clawback,
  or bulk crediting of existing employees.
- **Dependency/framework baseline:** no new security review or framework
  migration is proposed absent new evidence of regression.

## 4. Approved decision register

| ID | Approved rule and implementation safeguard |
|---|---|
| D01 | **FEFO**: consume the earliest-expiring eligible entitlement first; oldest source is the tie-breaker. Consumption attribution must be deterministic and auditable by entitlement provenance. |
| D02 | **Strict boundary**: use company-local dates; the expiry date is the first unusable day, so the prior date is the last usable date. Zero expiry months means no expiry. Clearly communicate the last usable date to HR, managers, and employees. |
| D03 | **Conditional cap handling**: forfeiture is permitted only when explicitly configured in an approved company policy and allowed by applicable employment requirements. Otherwise preserve excess as deferred entitlement; define availability, expiry, and carry-forward before use; prevent duplicate releases; lowering a cap never reduces existing balances. Keep policies requiring unsupported deferred behavior disabled. |
| D04 | **Prospective midyear changes**: apply the new entitlement rate from its effective date; preserve historical credits and consumption; never automatically claw back previously credited leave. |
| D05 | **Policy-year boundary changes**: default to the next approved policy-year boundary. An explicitly authorized transition period is allowed only after its proration, carry-forward, and expiry rules are fully defined. |
| D06 | **Historical balances/reconciliation**: preserve immutable ledger history and do not infer provenance. Existing employees default to `PENDING`; require tenant-scoped authorization and verified evidence. Company-wide approval requires two distinct authorized people and prohibits self-approval. Invalidate stale review state when employee, policy, or ledger inputs change. Ledger apply remains blocked until separately authorized; historical-date imports cannot bypass the gate. |
| D07 | **Retrospective employment corrections**: require verified HR evidence, effective dates, reason, authorization, preview, and immutable audit. Apply only through compensating ledger entries; never rewrite ledger history or infer missing employment intervals. |
| D08 | **Negative balances**: disabled by default. Where explicitly allowed, require a numeric negative floor, authorized approval, employee-visible recovery terms, and audit history. Never silently clamp existing negative balances. |
| D09 | **Missed periods**: recover every due period chronologically and idempotently using the policy versions and employment intervals effective for that period. Order accrual/carry-forward/expiry and related events by effective date; distinguish effective dates from posting timestamps; stop on ambiguous history. The future scheduler must use bounded batches and safe continuation checkpoints. |
| D10 | **Company lifecycle**: suspension pauses automatic processing but preserves eligible employee entitlement; catch up valid periods after explicit reactivation. Company, employee employment, and account status remain independent. Archive stops future accrual from its audited effective date; restoring an archived company does not restart accrual—require explicit reactivation and verification. |
| D11 | **Floating holidays**: keep optional/floating entitlement separate from public/company calendar events and paid leave balances. Prorate floating entitlement only when policy explicitly requires it. Floating entitlement implementation remains Phase 4. |
| D12 | **Eligibility dimensions**: use department/all-employee scope initially. Do not infer unsupported employee groups; keep policies requiring unsupported dimensions disabled until authoritative attributes and rules are implemented. |

These approvals settle the policy choices but do not authorize production
allocation, historical ledger adjustment, company-wide reconciliation apply,
or deployment. The phase-specific boundary and approval status are recorded in
the Phase 2.6 implementation report.
