ALTER TABLE leave_balance_operations
    ADD COLUMN entitlement_source VARCHAR(40);

ALTER TABLE leave_balance_operations DISABLE TRIGGER trg_leave_balance_operations_immutable;

UPDATE leave_balance_operations
SET entitlement_source = CASE operation_type
    WHEN 'INITIAL_ALLOCATION' THEN 'UPFRONT_ALLOCATION'
    WHEN 'PERIODIC_ACCRUAL' THEN 'PERIODIC_ACCRUAL'
    WHEN 'CARRY_FORWARD' THEN 'CARRY_FORWARD'
    WHEN 'MANUAL_ADJUSTMENT' THEN 'VERIFIED_MANUAL_CREDIT'
    WHEN 'POLICY_ADJUSTMENT' THEN 'AUTHORIZED_RECONCILIATION_ADJUSTMENT'
    WHEN 'ELIGIBILITY_ADJUSTMENT' THEN 'AUTHORIZED_RECONCILIATION_ADJUSTMENT'
    WHEN 'EXPIRY' THEN 'EXPIRY'
    WHEN 'CONSUMPTION' THEN 'CONSUMPTION'
    WHEN 'RESTORATION' THEN 'RESTORATION'
    WHEN 'REVERSAL' THEN 'REVERSAL'
END
WHERE entitlement_source IS NULL;

ALTER TABLE leave_balance_operations ENABLE TRIGGER trg_leave_balance_operations_immutable;

ALTER TABLE leave_balance_operations
    ALTER COLUMN entitlement_source SET NOT NULL,
    ADD CONSTRAINT ck_leave_balance_operation_entitlement_source
        CHECK (entitlement_source IN (
            'PERIODIC_ACCRUAL', 'UPFRONT_ALLOCATION', 'CARRY_FORWARD',
            'VERIFIED_MANUAL_CREDIT', 'AUTHORIZED_RECONCILIATION_ADJUSTMENT',
            'DEFERRED_ENTITLEMENT', 'CONSUMPTION', 'EXPIRY',
            'RESTORATION', 'REVERSAL', 'POLICY_ADJUSTMENT'
        ));

CREATE INDEX idx_leave_balance_operations_entitlement_source
    ON leave_balance_operations(company_id, employee_id, leave_type, entitlement_source,
                                 policy_year_start, accrual_period_start);

CREATE FUNCTION validate_leave_balance_entitlement_source() RETURNS trigger AS $$
BEGIN
    IF (NEW.operation_type = 'INITIAL_ALLOCATION'
            AND NEW.entitlement_source <> 'UPFRONT_ALLOCATION')
       OR (NEW.operation_type = 'PERIODIC_ACCRUAL'
            AND NEW.entitlement_source <> 'PERIODIC_ACCRUAL')
       OR (NEW.operation_type = 'CARRY_FORWARD'
            AND NEW.entitlement_source <> 'CARRY_FORWARD')
       OR (NEW.operation_type = 'MANUAL_ADJUSTMENT'
            AND NEW.entitlement_source <> 'VERIFIED_MANUAL_CREDIT')
       OR (NEW.operation_type IN ('POLICY_ADJUSTMENT', 'ELIGIBILITY_ADJUSTMENT')
            AND NEW.entitlement_source <> 'AUTHORIZED_RECONCILIATION_ADJUSTMENT')
       OR (NEW.operation_type = 'EXPIRY'
            AND NEW.entitlement_source <> 'EXPIRY')
       OR (NEW.operation_type = 'CONSUMPTION'
            AND NEW.entitlement_source <> 'CONSUMPTION')
       OR (NEW.operation_type = 'RESTORATION'
            AND NEW.entitlement_source <> 'RESTORATION')
       OR (NEW.operation_type = 'REVERSAL'
            AND NEW.entitlement_source <> 'REVERSAL') THEN
        RAISE EXCEPTION 'leave entitlement source does not match the immutable operation type';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_leave_balance_entitlement_source_validate
    BEFORE INSERT ON leave_balance_operations
    FOR EACH ROW EXECUTE FUNCTION validate_leave_balance_entitlement_source();

COMMENT ON COLUMN leave_balance_operations.entitlement_source IS
    'Auditable entitlement provenance; does not define an independent balance source.';
