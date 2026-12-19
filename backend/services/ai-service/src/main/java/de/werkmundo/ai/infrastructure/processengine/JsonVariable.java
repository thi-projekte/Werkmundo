package de.werkmundo.ai.infrastructure.processengine;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.io.JsonStringEncoder;

import java.util.Map;

/**
 * Typisierte Prozessvariable im Format der Camunda-7-/CIB-seven-REST-API.
 *
 * <p>Typ {@code "String"}: Das KI-Ergebnis geht als JSON-Text an die Engine. Im BPMN kann es
 * bei Bedarf per {@code S(angebotspositionen)} (Spin) geparst werden.
 * Typ {@code "Boolean"}: z.B. {@code positionsermittlungErfolgreich} fuer das Gateway.
 *
 * <p><b>Lange Texte:</b> Die Engine speichert {@code String}-Variablen hoechstens
 * {@value #MAX_STRING_LENGTH} Zeichen lang (Spalte {@code TEXT_}); laengere lehnt sie ab und die
 * Korrelation scheitert. Laengere Texte gehen deshalb als Typ {@code "Object"} mit
 * {@code java.lang.String} (JSON-serialisiert) an die Engine. Sie liegen dann als Binaerdaten ohne
 * Laengengrenze vor; {@code execution.getVariable(...)} liefert im BPMN trotzdem denselben String.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record JsonVariable(Object value, String type, Map<String, String> valueInfo) {

    /** Laengste Zeichenkette, die die Engine als Typ {@code String} speichern kann. */
    public static final int MAX_STRING_LENGTH = 4000;

    public JsonVariable(Object value, String type) {
        this(value, type, null);
    }

    public static JsonVariable ofJsonString(String json) {
        return ofText(json);
    }

    /** {@code String} bis {@value #MAX_STRING_LENGTH} Zeichen, sonst {@code Object}/{@code java.lang.String}. */
    public static JsonVariable ofText(String text) {
        if (text == null || text.length() <= MAX_STRING_LENGTH) {
            return new JsonVariable(text, "String");
        }
        String serialisiert = "\"" + new String(JsonStringEncoder.getInstance().quoteAsString(text)) + "\"";
        return new JsonVariable(serialisiert, "Object", Map.of(
                "objectTypeName", "java.lang.String",
                "serializationDataFormat", "application/json"));
    }

    public static JsonVariable ofBoolean(boolean value) {
        return new JsonVariable(value, "Boolean");
    }
}
