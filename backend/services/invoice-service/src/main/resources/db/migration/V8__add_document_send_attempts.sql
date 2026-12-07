CREATE TABLE document_send_attempts (
    attempt_id UUID PRIMARY KEY,
    document_id TEXT NOT NULL REFERENCES documents(id) ON DELETE CASCADE,
    document_type TEXT NOT NULL CHECK (document_type IN ('OFFER', 'INVOICE')),
    reference_id TEXT NOT NULL,
    recipient_email TEXT NOT NULL,
    attempted_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    completed_at TIMESTAMPTZ,
    result TEXT NOT NULL CHECK (result IN ('IN_PROGRESS', 'SENT', 'FAILED')),
    error_message TEXT,
    CONSTRAINT document_send_attempts_document_attempt_unique
        UNIQUE (document_id, attempt_id)
);

CREATE INDEX document_send_attempts_document_attempted_idx
    ON document_send_attempts (document_id, attempted_at DESC, attempt_id DESC);
