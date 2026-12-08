package de.werkmundo.ai.infrastructure.processengine;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Body fuer {@code POST /engine-rest/message}. Die Engine findet die wartende Prozessinstanz
 * ueber {@code businessKey} + {@code messageName} und schreibt die {@code processVariables}.
 *
 * <pre>
 * { "messageName": "angebotspositionenEingegangen", "businessKey": "angebot-123",
 *   "processVariables": {
 *     "positionsermittlungErfolgreich": { "value": true, "type": "Boolean" },
 *     "angebotspositionen": { "value": "{...}", "type": "String" },
 *     "ergebnisKI":         { "value": "{...}", "type": "String" } } }
 * </pre>
 *
 * <p>Bei einem Fehlschlag ist {@code positionsermittlungErfolgreich=false} und die beiden
 * Ergebnis-Variablen fehlen.
 */
public record CamundaCorrelationRequest(
        String messageName,
        String businessKey,
        Map<String, JsonVariable> processVariables
) {

    /** Erfolgreiche Positionsermittlung mit Message-Namen aus dem BPMN-Modell 03. */
    public static CamundaCorrelationRequest angebotspositionen(String businessKey, String ergebnisJson,
                                                               boolean erfolgreich) {
        return angebotspositionen(WorkflowMessageNames.ANGEBOTSPOSITIONEN_MESSAGE, businessKey, ergebnisJson,
                erfolgreich);
    }

    /**
     * @param ergebnisJson KI-Ergebnis als JSON oder {@code null} (dann nur das Erfolgs-Flag)
     */
    public static CamundaCorrelationRequest angebotspositionen(String messageName, String businessKey,
                                                               String ergebnisJson, boolean erfolgreich) {
        Map<String, JsonVariable> variablen = new LinkedHashMap<>();
        variablen.put(WorkflowMessageNames.ERFOLGREICH_VARIABLE, JsonVariable.ofBoolean(erfolgreich));
        if (ergebnisJson != null) {
            variablen.put(WorkflowMessageNames.ANGEBOTSPOSITIONEN_VARIABLE, JsonVariable.ofJsonString(ergebnisJson));
            variablen.put(WorkflowMessageNames.ERGEBNIS_KI_VARIABLE, JsonVariable.ofJsonString(ergebnisJson));
        }
        return new CamundaCorrelationRequest(messageName, businessKey, Collections.unmodifiableMap(variablen));
    }
}
