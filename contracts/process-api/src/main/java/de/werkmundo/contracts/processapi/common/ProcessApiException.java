package de.werkmundo.contracts.processapi.common;

/**
 * Fehler, den die process-api an die Engine meldet.
 *
 * <table>
 *   <tr><th>HTTP</th><th>fehlercode</th><th>Bedeutung in BPMN</th></tr>
 *   <tr><td>400</td><td>PFLICHTFELD_FEHLT</td><td>Modellierungsfehler (Variable fehlt) → Incident</td></tr>
 *   <tr><td>422</td><td>z.B. POSITIONSERMITTLUNG_ABGELEHNT</td><td>Backend lehnt fachlich ab (4xx) → BPMN-Error, wo modelliert</td></tr>
 *   <tr><td>502</td><td>BACKEND_FEHLER / BACKEND_NICHT_ERREICHBAR</td><td>technisch → Retry R3/PT1M → Incident</td></tr>
 * </table>
 */
public class ProcessApiException extends RuntimeException {

    private final int httpStatus;
    private final String fehlercode;
    private final Backend backend;
    private final Integer backendStatus;

    private ProcessApiException(int httpStatus, String fehlercode, String meldung, Backend backend,
                                Integer backendStatus) {
        super(meldung);
        this.httpStatus = httpStatus;
        this.fehlercode = fehlercode;
        this.backend = backend;
        this.backendStatus = backendStatus;
    }

    public static ProcessApiException pflichtfeldFehlt(String feld) {
        return new ProcessApiException(400, "PFLICHTFELD_FEHLT",
                "Pflichtfeld '" + feld + "' fehlt im Aufruf aus BPMN.", null, null);
    }

    public static ProcessApiException ungueltig(String meldung) {
        return new ProcessApiException(400, "UNGUELTIGER_WERT", meldung, null, null);
    }

    public static ProcessApiException abgelehnt(String fehlercode, Backend backend, int backendStatus, String body) {
        return new ProcessApiException(422, fehlercode,
                backend.serviceName() + " hat den Aufruf abgelehnt (HTTP " + backendStatus + "): " + kurz(body),
                backend, backendStatus);
    }

    public static ProcessApiException backendFehler(Backend backend, int backendStatus, String body) {
        return new ProcessApiException(502, "BACKEND_FEHLER",
                backend.serviceName() + " antwortet mit HTTP " + backendStatus + ": " + kurz(body),
                backend, backendStatus);
    }

    public static ProcessApiException nichtErreichbar(Backend backend, Exception ursache) {
        return new ProcessApiException(502, "BACKEND_NICHT_ERREICHBAR",
                backend.serviceName() + " ist nicht erreichbar: " + ursache.getMessage(), backend, null);
    }

    public static ProcessApiException tokenFehler(String meldung) {
        return new ProcessApiException(502, "TECHNISCHES_TOKEN_FEHLT", meldung, null, null);
    }

    private static String kurz(String body) {
        if (body == null || body.isBlank()) {
            return "(leer)";
        }
        return body.length() > 300 ? body.substring(0, 300) + "…" : body;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String fehlercode() {
        return fehlercode;
    }

    public Backend backend() {
        return backend;
    }

    public Integer backendStatus() {
        return backendStatus;
    }
}
