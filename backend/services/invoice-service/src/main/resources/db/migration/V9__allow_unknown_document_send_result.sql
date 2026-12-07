ALTER TABLE document_send_attempts
    DROP CONSTRAINT document_send_attempts_result_check;

ALTER TABLE document_send_attempts
    ADD CONSTRAINT document_send_attempts_result_check
    CHECK (result IN ('IN_PROGRESS', 'SENT', 'FAILED', 'UNKNOWN'));