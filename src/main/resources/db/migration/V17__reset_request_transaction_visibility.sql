LOCK TABLE password_reset_request_queue_state, password_reset_request_queue IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM password_reset_request_queue WHERE status IN ('PENDING', 'PROCESSING')) THEN
        RAISE EXCEPTION 'Drain all pending and processing password reset requests before applying V17';
    END IF;
END;
$$;

ALTER TABLE user_accounts ADD COLUMN reset_security_xid xid8;
ALTER TABLE password_reset_request_queue ADD COLUMN intake_snapshot pg_snapshot;
ALTER TABLE password_reset_request_queue ADD CONSTRAINT ck_reset_request_intake_snapshot
    CHECK (status NOT IN ('PENDING', 'PROCESSING') OR intake_snapshot IS NOT NULL);

CREATE OR REPLACE FUNCTION update_reset_security_generation() RETURNS trigger AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        NEW.reset_security_generation := nextval('password_reset_security_generation');
        NEW.reset_security_xid := pg_current_xact_id();
    ELSIF NEW.active IS DISTINCT FROM OLD.active
        OR NEW.password_hash IS DISTINCT FROM OLD.password_hash
        OR NEW.token_version IS DISTINCT FROM OLD.token_version
        OR NEW.company_id IS DISTINCT FROM OLD.company_id
        OR NEW.email IS DISTINCT FROM OLD.email THEN
        NEW.reset_security_generation := nextval('password_reset_security_generation');
        NEW.reset_security_xid := pg_current_xact_id();
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
