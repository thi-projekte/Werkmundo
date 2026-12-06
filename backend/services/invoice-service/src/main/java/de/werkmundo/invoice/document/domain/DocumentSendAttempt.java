package de.werkmundo.invoice.document.domain;

import java.time.Instant;

public record DocumentSendAttempt(
        String attemptId,
        String documentId,
        DocumentType documentType,
        String referenceId,
        String recipientEmail,
        Instant attemptedAt,
        Instant completedAt,
        String result,
        String errorMessage) {
}
