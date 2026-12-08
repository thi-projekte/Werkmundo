package de.werkmundo.ai.infrastructure.processengine;

/**
 * Typisierte Prozessvariable im Format der Camunda-7-/CIB-seven-REST-API.
 *
 * <p>Typ {@code "String"}: Das KI-Ergebnis geht als JSON-Text an die Engine. Im BPMN kann es
 * bei Bedarf per {@code S(angebotspositionen)} (Spin) geparst werden.
 * Typ {@code "Boolean"}: z.B. {@code positionsermittlungErfolgreich} fuer das Gateway.
 */
public record JsonVariable(Object value, String type) {

    public static JsonVariable ofJsonString(String json) {
        return new JsonVariable(json, "String");
    }

    public static JsonVariable ofBoolean(boolean value) {
        return new JsonVariable(value, "Boolean");
    }
}
