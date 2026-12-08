package de.werkmundo.ai.api.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import de.werkmundo.ai.domain.AnalyseAuftrag;
import de.werkmundo.ai.domain.Angebotspositionen;
import de.werkmundo.ai.domain.Vorlage;

/**
 * Payload von {@code POST /ai/process} bzw. {@code POST /ai/analysen}, wie ihn die Process
 * Engine schickt. JSON-Schema: {@code contracts/ai/AiAnalysisRequest.json}.
 *
 * <p>Erstangebot: {@code sprachschnipsel} (Text der Spracheingabe), {@code vorlage} optional.
 * Korrektur: {@code strukturierteAngebotspositionen} + {@code korrekturschnipsel}.
 * {@code businessKey} darf auch als {@code angebotId} kommen (Business Key im BPMN-Modell),
 * {@code handwerkerId} auch im Body statt im Header {@code X-Handwerker-Id}.
 * Kundendaten werden nicht uebergeben. Zusaetzliche Felder (z.B. {@code spracheingabeId})
 * werden ignoriert.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AiAnalysisRequest(
        @JsonAlias("angebotId") String businessKey,
        String handwerkerId,
        Vorlage vorlage,
        @JsonAlias({"speechSnippet", "spracheingabe"}) String sprachschnipsel,
        Angebotspositionen strukturierteAngebotspositionen,
        String korrekturschnipsel
) {

    /**
     * Uebersetzt in den Domain-Auftrag; wirft {@code UngueltigerAuftragException}, wenn unvollstaendig.
     *
     * @param handwerkerIdHeader Wert aus {@code X-Handwerker-Id}; hat Vorrang vor dem Body-Feld
     */
    public AnalyseAuftrag toAuftrag(String handwerkerIdHeader) {
        String hw = handwerkerIdHeader != null && !handwerkerIdHeader.isBlank() ? handwerkerIdHeader : handwerkerId;
        return AnalyseAuftrag.of(businessKey, hw, vorlage, sprachschnipsel,
                strukturierteAngebotspositionen, korrekturschnipsel);
    }
}
