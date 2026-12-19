package de.werkmundo.ai.infrastructure.processengine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Format der Message-Korrelation (contracts/workflow/ErgebnisKiMessage.json, BPMN-Modell 03). */
class CamundaCorrelationRequestTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void topLevelFelder_mitMessageNameAusModell03() {
        JsonNode json = mapper.valueToTree(CamundaCorrelationRequest.angebotspositionen("BK-001", "{}", true));
        assertEquals("angebotspositionenEingegangen", json.get("messageName").asText());
        assertEquals("BK-001", json.get("businessKey").asText());
        assertEquals(3, json.size());
    }

    @Test
    void ergebnis_istStringTyped_undValueIstText() {
        JsonNode variablen = mapper.valueToTree(
                CamundaCorrelationRequest.angebotspositionen("BK-002", "{\"nested\":{\"k\":1}}", true))
                .get("processVariables");
        JsonNode variable = variablen.get("angebotspositionen");
        assertEquals("String", variable.get("type").asText(), "Die PE parst den Inhalt bei Bedarf per S()");
        assertTrue(variable.get("value").isTextual());
        assertEquals("{\"nested\":{\"k\":1}}", variable.get("value").asText());
        assertEquals(variable, variablen.get("ergebnisKI"), "ergebnisKI bleibt zur Kompatibilitaet erhalten");
    }

    @Test
    void erfolgsFlag_istBooleanTyped() {
        JsonNode flag = mapper.valueToTree(CamundaCorrelationRequest.angebotspositionen("BK-003", "{}", true))
                .get("processVariables").get("positionsermittlungErfolgreich");
        assertEquals("Boolean", flag.get("type").asText());
        assertTrue(flag.get("value").isBoolean());
        assertTrue(flag.get("value").asBoolean());
    }

    @Test
    void fehlschlag_nurMitFlag() {
        JsonNode variablen = mapper.valueToTree(CamundaCorrelationRequest.angebotspositionen("BK-004", null, false))
                .get("processVariables");
        assertEquals(1, variablen.size());
        assertFalse(variablen.get("positionsermittlungErfolgreich").get("value").asBoolean());
    }

    @Test
    void langesErgebnis_gehtAlsObjectStringAnDieEngine() throws Exception {
        String lang = "{\"text\":\"" + "ä\"".repeat(2500) + "\"}";
        JsonVariable v = JsonVariable.ofJsonString(lang);
        org.junit.jupiter.api.Assertions.assertEquals("Object", v.type());
        org.junit.jupiter.api.Assertions.assertEquals("java.lang.String", v.valueInfo().get("objectTypeName"));
        org.junit.jupiter.api.Assertions.assertEquals(lang,
                new com.fasterxml.jackson.databind.ObjectMapper().readValue((String) v.value(), String.class));
        org.junit.jupiter.api.Assertions.assertEquals("String", JsonVariable.ofJsonString("{}").type());
        org.junit.jupiter.api.Assertions.assertNull(JsonVariable.ofJsonString("{}").valueInfo());
    }
}
