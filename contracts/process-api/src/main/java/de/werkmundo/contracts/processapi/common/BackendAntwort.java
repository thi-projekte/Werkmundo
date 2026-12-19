package de.werkmundo.contracts.processapi.common;

/**
 * Antwort eines Backend-Services.
 *
 * @param backend    aufgerufener Service
 * @param status     HTTP-Status des Service
 * @param body       Antwort-Body (kann leer sein)
 */
public record BackendAntwort(Backend backend, int status, String body) {

    public boolean erfolgreich() {
        return status >= 200 && status < 300;
    }

    /**
     * Gibt die Antwort zurueck, wenn der Service 2xx geantwortet hat. Sonst:
     * 4xx = fachliche Ablehnung (process-api antwortet 422 mit {@code fehlercodeBeiAblehnung}),
     * 5xx = technischer Fehler (process-api antwortet 502, die Engine wiederholt den Schritt).
     */
    public BackendAntwort pruefen(String fehlercodeBeiAblehnung) {
        if (erfolgreich()) {
            return this;
        }
        if (status >= 400 && status < 500) {
            throw ProcessApiException.abgelehnt(fehlercodeBeiAblehnung, backend, status, body);
        }
        throw ProcessApiException.backendFehler(backend, status, body);
    }
}
