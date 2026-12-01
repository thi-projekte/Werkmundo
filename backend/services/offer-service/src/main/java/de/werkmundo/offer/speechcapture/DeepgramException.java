package de.werkmundo.offer.speechcapture;

public class DeepgramException extends TranscriptionException {

    public DeepgramException(String message) {
        super(message);
    }

    public DeepgramException(String message, Throwable cause) {
        super(message, cause);
    }
}
