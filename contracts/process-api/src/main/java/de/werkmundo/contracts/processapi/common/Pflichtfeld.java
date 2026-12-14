package de.werkmundo.contracts.processapi.common;

/**
 * Prueft die Felder, die BPMN mitschicken muss. Fehlt eines, ist das ein
 * Modellierungsfehler (falscher Variablenname) und die process-api antwortet 400.
 */
public final class Pflichtfeld {

    private Pflichtfeld() {
    }

    public static String text(String wert, String feld) {
        if (wert == null || wert.isBlank()) {
            throw ProcessApiException.pflichtfeldFehlt(feld);
        }
        return wert;
    }

    public static <T> T objekt(T wert, String feld) {
        if (wert == null) {
            throw ProcessApiException.pflichtfeldFehlt(feld);
        }
        return wert;
    }
}
