package de.werkmundo.ai.application;

/**
 * Das LLM hat geantwortet, die Antwort ist aber kein verwertbares JSON (z.B. abgeschnitten oder
 * reiner Freitext). Anders als bei Netzwerk-/HTTP-Fehlern lohnt hier ein erneuter Aufruf.
 */
public class UnlesbareAntwortException extends LlmException {

    public UnlesbareAntwortException(String message) {
        super(message);
    }

    public UnlesbareAntwortException(String message, Throwable cause) {
        super(message, cause);
    }
}
