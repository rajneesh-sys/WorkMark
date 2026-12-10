CREATE TABLE report_export_audit_events (
    id UUID PRIMARY KEY,
    request_id UUID NOT NULL,
    company_id UUID NOT NULL REFERENCES companies(id),
    actor_id UUID NOT NULL,
    actor_role VARCHAR(30) NOT NULL CHECK (actor_role IN ('COMPANY_ADMIN', 'HR', 'MANAGER', 'EMPLOYEE')),
    report_type VARCHAR(40) NOT NULL,
    export_format VARCHAR(8) NOT NULL CHECK (export_format IN ('CSV', 'XLSX')),
    event_type VARCHAR(24) NOT NULL CHECK (event_type IN (
        'REQUESTED', 'STARTED', 'GENERATED', 'REJECTED', 'FAILED',
        'DELIVERY_STARTED', 'DELIVERY_COMPLETED', 'DELIVERY_INTERRUPTED'
    )),
    event_at TIMESTAMPTZ NOT NULL,
    row_count BIGINT CHECK (row_count IS NULL OR row_count >= 0),
    duration_ms BIGINT CHECK (duration_ms IS NULL OR duration_ms >= 0),
    failure_code VARCHAR(32) CHECK (failure_code IS NULL OR failure_code IN (
        'VALIDATION', 'TOO_LARGE', 'CONCURRENCY_LIMIT', 'AUTHORIZATION', 'GENERATION', 'DELIVERY'
    )),
    CONSTRAINT fk_export_audit_actor FOREIGN KEY (actor_id, company_id)
        REFERENCES user_accounts(id, company_id),
    CONSTRAINT uq_export_audit_event UNIQUE (request_id, event_type)
);

CREATE INDEX idx_export_audit_company_time ON report_export_audit_events(company_id, event_at DESC);
CREATE INDEX idx_export_audit_request ON report_export_audit_events(request_id, event_at);

CREATE FUNCTION prevent_report_export_audit_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'report export audit events are immutable';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_report_export_audit_immutable
    BEFORE UPDATE OR DELETE ON report_export_audit_events
    FOR EACH ROW EXECUTE FUNCTION prevent_report_export_audit_mutation();
