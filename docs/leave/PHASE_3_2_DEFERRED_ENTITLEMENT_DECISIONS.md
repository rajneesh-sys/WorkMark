# WorkMark GAP 4 - Phase 3.2 Deferred Entitlement Decisions

## D03.1 Availability

Deferred entitlement is earned but not spendable. It is stored in a supporting transaction-state
table; the immutable leave ledger remains the only available-balance authority.

## D03.2 Release trigger

Release occurs only after an eligible balance reduction or approved cap increase creates positive
capacity. Company, employee, employment, reconciliation, policy, expiry and capacity are revalidated
inside the release transaction. Uncommitted/reserved balances do not trigger release.

## D03.3 Release ordering

Deferred lots release by earliest expiry, then oldest effective time, then immutable UUID. A lot
without expiry is ordered after expiring lots.

## D03.4 Expiry

The original applicable expiry boundary is preserved on the deferred lot. Release cannot reset or
extend it. Strict expiry blocks release. Expiry and forfeiture require the policy to explicitly
support the applicable treatment.

## D03.5 Carry-forward

Deferred carry-forward is permitted only for `DEFERRED` policies with a positive carry-forward
limit. Available entitlement is ordered before deferred entitlement in the combined carry limit;
this is the implemented deterministic rule. The deferred carry remainder is tracked in the lot
state and never added to the available ledger balance.

## D03.6 Policy changes

Existing deferred lots remain untouched by policy changes. New policy rates apply prospectively.
No clawback or existing-balance reduction is performed for a cap decrease.

## D03.7 Employment lifecycle

Release stops for inactive employment and inactive/suspended companies. Reactivation does not
restore expired deferred amounts or generate inactive-period credits.

## D03.8 Audit

Deferred records retain earned, remaining, released and expired amounts, policy version, policy
year, period, effective/expiry dates and creation/release operation identities.
