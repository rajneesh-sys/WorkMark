CREATE SEQUENCE password_reset_security_generation;

ALTER TABLE user_accounts ADD COLUMN reset_security_generation BIGINT NOT NULL DEFAULT 0;

CREATE FUNCTION update_reset_security_generation() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        NEW.reset_security_generation := nextval('password_reset_security_generation');
    ELSIF NEW.active IS DISTINCT FROM OLD.active
        OR NEW.password_hash IS DISTINCT FROM OLD.password_hash
        OR NEW.token_version IS DISTINCT FROM OLD.token_version
        OR NEW.company_id IS DISTINCT FROM OLD.company_id
        OR NEW.email IS DISTINCT FROM OLD.email THEN
        NEW.reset_security_generation := nextval('password_reset_security_generation');
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_reset_security_generation
    BEFORE INSERT OR UPDATE ON user_accounts
    FOR EACH ROW EXECUTE FUNCTION update_reset_security_generation();

CREATE TABLE password_reset_request_queue_state (
    id SMALLINT PRIMARY KEY CHECK (id = 1),
    pending_count BIGINT NOT NULL CHECK (pending_count >= 0)
);

INSERT INTO password_reset_request_queue_state (id, pending_count) VALUES (1, 0);

CREATE TABLE password_reset_request_queue (
    id UUID PRIMARY KEY,
    payload_nonce BYTEA,
    payload_ciphertext BYTEA,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED', 'EXPIRED', 'FAILED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    account_admitted BOOLEAN,
    security_generation BIGINT NOT NULL DEFAULT nextval('password_reset_security_generation'),
    lease_token UUID,
    lease_until TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_password_reset_request_payload CHECK (
        (status IN ('PENDING', 'PROCESSING') AND payload_nonce IS NOT NULL AND payload_ciphertext IS NOT NULL)
        OR (status NOT IN ('PENDING', 'PROCESSING') AND payload_nonce IS NULL AND payload_ciphertext IS NULL)
    ),
    CONSTRAINT ck_password_reset_request_lease CHECK (
        (status = 'PROCESSING' AND lease_token IS NOT NULL AND lease_until IS NOT NULL)
        OR (status <> 'PROCESSING' AND lease_token IS NULL AND lease_until IS NULL)
    )
);

CREATE INDEX idx_password_reset_request_pending
    ON password_reset_request_queue (next_attempt_at, created_at) WHERE status = 'PENDING';
CREATE INDEX idx_password_reset_request_expiry
    ON password_reset_request_queue (expires_at) WHERE status IN ('PENDING', 'PROCESSING');
CREATE INDEX idx_password_reset_request_lease
    ON password_reset_request_queue (lease_until) WHERE status = 'PROCESSING';
CREATE INDEX idx_password_reset_request_retention
    ON password_reset_request_queue (updated_at) WHERE status NOT IN ('PENDING', 'PROCESSING');
