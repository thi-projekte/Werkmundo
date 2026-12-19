package de.werkmundo.offer.processengine;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Lange Sprachschnipsel (Aufnahmen ab etwa 4–5 Minuten) lehnt die Process Engine als
 * {@code String}-Variable ab (max. 4000 Zeichen). Sie gehen deshalb als {@code Object}/java.lang.String.
 */
class ProcessEngineTextVariableTest {

    @Test
    void kurzerText_bleibtString() {
        Map<String, Object> v = ProcessEngineClient.textVariable("Fünf Steckdosen im Wohnzimmer.");
        assertEquals("String", v.get("type"));
        assertEquals("Fünf Steckdosen im Wohnzimmer.", v.get("value"));
    }

    @Test
    void langerText_gehtAlsJsonSerialisierterJavaString() throws Exception {
        String lang = "Zählerschrank \"neu\" setzen.\n".repeat(200);
        Map<String, Object> v = ProcessEngineClient.textVariable(lang);

        assertEquals("Object", v.get("type"));
        assertEquals(Map.of("objectTypeName", "java.lang.String", "serializationDataFormat", "application/json"),
                v.get("valueInfo"));
        assertEquals(lang, new ObjectMapper().readValue((String) v.get("value"), String.class));
    }
}
