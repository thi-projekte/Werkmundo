package de.werkmundo.contracts.processapi.ki;

import com.fasterxml.jackson.databind.JsonNode;

import de.werkmundo.contracts.processapi.common.Backend;
import de.werkmundo.contracts.processapi.common.BackendClient;
import de.werkmundo.contracts.processapi.common.Pflichtfeld;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.logging.Logger;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * BPMN 03 Positionsermittlung → ai-service.
 */
@Path("/process-api/ki")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class KiProcessResource {

    private static final Logger LOG = Logger.getLogger(KiProcessResource.class);

    /** Fehlercode = errorCode des Error-Boundary-Events in 03. */
    static final String POSITIONSERMITTLUNG_ABGELEHNT = "POSITIONSERMITTLUNG_ABGELEHNT";

    @Inject
    BackendClient backend;

    /**
     * Variablen aus BPMN 03, Namen wie im Code ({@code AiAnalysisRequest}).
     *
     * @param businessKey     Business Key der Prozessinstanz ({@code angebot-<UUID>})
     * @param handwerkerId    aus Message {@code angebotPayload}
     * @param sprachschnipsel Text der Spracheingabe, aus Message {@code angebotPayload}
     * @param vorlage         optional, aus Message {@code angebotPayload}
     */
    public record PositionsermittlungRequest(String businessKey, String handwerkerId, String sprachschnipsel,
                                             JsonNode vorlage) {
    }

    /**
     * 03 „Auftrag zur Positionsermittlung senden“ → ai-service {@code POST /ai/analysen}.
     *
     * <p>Antwort 202: Der Auftrag ist angenommen, das Token geht weiter zu „Angebotspositionen empfangen“.
     * Das Ergebnis korreliert der ai-service selbst als Message {@code angebotspositionenEingegangen}.
     * Lehnt der ai-service ab (4xx), antwortet die process-api 422 {@code POSITIONSERMITTLUNG_ABGELEHNT}.
     */
    @POST
    @Path("/positionsermittlung")
    public Response positionsermittlung(PositionsermittlungRequest request) {
        Pflichtfeld.objekt(request, "body");
        String businessKey = Pflichtfeld.text(request.businessKey(), "businessKey");
        String handwerkerId = Pflichtfeld.text(request.handwerkerId(), "handwerkerId");
        String sprachschnipsel = Pflichtfeld.text(request.sprachschnipsel(), "sprachschnipsel");
        LOG.infof("BPMN -> process-api ki/positionsermittlung (businessKey=%s)", businessKey);

        if (backend.istStub(Backend.AI_SERVICE)) {
            LOG.infof("STUB ai-service: kein Aufruf, angebotspositionenEingegangen muss manuell korreliert werden.");
            return Response.accepted().build();
        }

        Map<String, Object> aiAnalysisRequest = new LinkedHashMap<>();
        aiAnalysisRequest.put("businessKey", businessKey);
        aiAnalysisRequest.put("handwerkerId", handwerkerId);
        aiAnalysisRequest.put("sprachschnipsel", sprachschnipsel);
        aiAnalysisRequest.put("vorlage", request.vorlage() == null || request.vorlage().isNull() ? null : request.vorlage());

        backend.post(Backend.AI_SERVICE, "/ai/analysen", aiAnalysisRequest, Map.of("X-Handwerker-Id", handwerkerId))
                .pruefen(POSITIONSERMITTLUNG_ABGELEHNT);
        return Response.accepted().build();
    }
}
