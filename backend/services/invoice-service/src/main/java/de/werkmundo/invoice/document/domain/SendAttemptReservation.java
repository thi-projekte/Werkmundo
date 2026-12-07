package de.werkmundo.invoice.document.domain;

public record SendAttemptReservation(DocumentSendAttempt attempt, boolean shouldSend) {
}
