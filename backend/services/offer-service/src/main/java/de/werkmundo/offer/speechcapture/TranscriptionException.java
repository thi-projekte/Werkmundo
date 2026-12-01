package de.werkmundo.offer.speechcapture;

/** Fehler bei der Speech-to-Text-Transkription, unabhaengig vom Anbieter. */
public class TranscriptionException extends Exception {

    public TranscriptionException(String message) {
        super(message);
    }

    public TranscriptionException(String message, Throwable cause) {
        super(message, cause);
    }
}
