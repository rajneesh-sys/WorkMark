ALTER TABLE companies DROP CONSTRAINT companies_status_check;
ALTER TABLE companies ADD CONSTRAINT companies_status_check
    CHECK (status IN ('ACTIVE', 'INACTIVE', 'ARCHIVED'));

ALTER TABLE company_status_history DROP CONSTRAINT company_status_history_previous_status_check;
ALTER TABLE company_status_history DROP CONSTRAINT company_status_history_new_status_check;
ALTER TABLE company_status_history
    ADD CONSTRAINT company_status_history_previous_status_check
        CHECK (previous_status IN ('ACTIVE', 'INACTIVE', 'ARCHIVED')),
    ADD CONSTRAINT company_status_history_new_status_check
        CHECK (new_status IN ('ACTIVE', 'INACTIVE', 'ARCHIVED')),
    ADD COLUMN reason VARCHAR(1000);

ALTER TABLE user_accounts ADD COLUMN activation_resent_at TIMESTAMPTZ,
    ADD COLUMN row_version BIGINT NOT NULL DEFAULT 0;

CREATE INDEX idx_companies_status_created_id ON companies(status, created_at, id);
CREATE INDEX idx_companies_name_lower ON companies(lower(company_name));
CREATE INDEX idx_user_company_admin ON user_accounts(company_id, created_at, id)
    WHERE role = 'COMPANY_ADMIN';

CREATE TABLE company_activation_resend_history (
    id UUID PRIMARY KEY,
    company_id UUID NOT NULL REFERENCES companies(id),
    account_id UUID NOT NULL REFERENCES user_accounts(id),
    actor_id UUID NOT NULL REFERENCES user_accounts(id),
    occurred_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX idx_company_activation_resend_history_company
    ON company_activation_resend_history(company_id, occurred_at DESC);
CREATE TRIGGER trg_company_activation_resend_history_immutable
    BEFORE UPDATE OR DELETE ON company_activation_resend_history
    FOR EACH ROW EXECUTE FUNCTION prevent_company_status_history_mutation();
