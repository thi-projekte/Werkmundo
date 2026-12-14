package de.werkmundo.contracts.processapi.angebot;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import de.werkmundo.contracts.processapi.common.Backend;
import de.werkmundo.contracts.processapi.common.BackendClient;
import de.werkmundo.contracts.processapi.common.Pflichtfeld;
import de.werkmundo.contracts.processapi.common.ProcessApiException;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.logging.Logger;

import java.io.IOException;
import java.util.Map;

/**
 * BPMN 01, 02 und 05 → offer-service. Alle Endpunkte antworten bei Erfolg nur mit 204.
 *
 * <p>Den Angebotsentwurf legt der offer-service an ({@code POST /angebote/{businessKey}/entwurf});
 * wartet der Request "Angebot erstellen" des Handwerkers noch, übernimmt er das mit seinem Token.
 */
@Path("/process-api/angebote")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class AngebotProcessResource {

    private static final Logger LOG = Logger.getLogger(AngebotProcessResource.class);
    private static final String ANGEBOT_ABGELEHNT = "ANGEBOT_ABGELEHNT_DURCH_OFFER_SERVICE";

    @Inject
    BackendClient backend;

    @Inject
    ObjectMapper objectMapper;

    /** Business Key und Handwerker, reicht fuer alle Statusaenderungen am Angebot. */
    public record AngebotRequest(String businessKey, String handwerkerId) {
    }

    /**
     * @param angebotspositionen KI-Ergebnis aus Message {@code angebotspositionenEingegangen}
     *                           (Objekt {@code ErgebnisKi}; als JSON-String oder Objekt erlaubt)
     */
    public record AngebotsentwurfRequest(String businessKey, String handwerkerId, JsonNode angebotspositionen) {
    }

    /**
     * 02 „Angebotsentwurf erstellen“ → offer-service {@code POST /angebote/{businessKey}/entwurf}
     * mit {@code { "angebotspositionen": <ErgebnisKi> }}. Der Entwurf entsteht wie im Direktmodus (Status ENTWURF).
     */
    @POST
    @Path("/angebotsentwurf")
    public Response angebotsentwurf(AngebotsentwurfRequest request) {
        Pflichtfeld.objekt(request, "body");
        String businessKey = Pflichtfeld.text(request.businessKey(), "businessKey");
        String handwerkerId = Pflichtfeld.text(request.handwerkerId(), "handwerkerId");
        ObjectNode positionen = alsObjekt(Pflichtfeld.objekt(request.angebotspositionen(), "angebotspositionen"));
        return entwurfAnlegen("angebotsentwurf", businessKey, handwerkerId, positionen);
    }

    /**
     * 02 „Leeren Angebotsentwurf erstellen“ → offer-service {@code POST /angebote/{businessKey}/entwurf}
     * mit {@code { "angebotspositionen": null }}: Entwurf ohne Positionen.
     */
    @POST
    @Path("/leerer-angebotsentwurf")
    public Response leererAngebotsentwurf(AngebotRequest request) {
        Pflichtfeld.objekt(request, "body");
        String businessKey = Pflichtfeld.text(request.businessKey(), "businessKey");
        String handwerkerId = Pflichtfeld.text(request.handwerkerId(), "handwerkerId");
        return entwurfAnlegen("leerer-angebotsentwurf", businessKey, handwerkerId, null);
    }

    /** 01 „Angebotsentwurf löschen“ (3 Monate nach dem Speichern) → offer-service {@code DELETE /api/offers/{businessKey}}. */
    @POST
    @Path("/loeschen")
    public Response loeschen(AngebotRequest request) {
        Pflichtfeld.objekt(request, "body");
        String businessKey = Pflichtfeld.text(request.businessKey(), "businessKey");
        String handwerkerId = Pflichtfeld.text(request.handwerkerId(), "handwerkerId");
        LOG.infof("BPMN -> process-api angebote/loeschen (businessKey=%s)", businessKey);
        if (stub()) {
            return Response.noContent().build();
        }
        backend.delete(Backend.OFFER_SERVICE, "/api/offers/" + BackendClient.segment(businessKey),
                        Map.of("X-Handwerker-Id", handwerkerId))
                .pruefen(ANGEBOT_ABGELEHNT);
        return Response.noContent().build();
    }

    /**
     * 05 „Angebot als abgelaufen kennzeichnen“. Der offer-service hat noch keinen Status ABGELAUFEN,
     * darum ohne Backend-Aufruf (TODO offer-service).
     */
    @POST
    @Path("/abgelaufen")
    public Response abgelaufen(AngebotRequest request) {
        Pflichtfeld.objekt(request, "body");
        String businessKey = Pflichtfeld.text(request.businessKey(), "businessKey");
        LOG.infof("BPMN -> process-api angebote/abgelaufen (businessKey=%s): STUB, offer-service kennt "
                + "keinen Status ABGELAUFEN", businessKey);
        return Response.noContent().build();
    }

    private Response entwurfAnlegen(String schritt, String businessKey, String handwerkerId, ObjectNode positionen) {
        LOG.infof("BPMN -> process-api angebote/%s (businessKey=%s)", schritt, businessKey);
        if (stub()) {
            return Response.noContent().build();
        }
        ObjectNode body = objectMapper.createObjectNode();
        body.set("angebotspositionen", positionen == null ? objectMapper.nullNode() : positionen);
        backend.post(Backend.OFFER_SERVICE, "/angebote/" + BackendClient.segment(businessKey) + "/entwurf",
                        body, Map.of("X-Handwerker-Id", handwerkerId))
                .pruefen(ANGEBOT_ABGELEHNT);
        return Response.noContent().build();
    }

    private boolean stub() {
        if (backend.istStub(Backend.OFFER_SERVICE)) {
            LOG.info("STUB offer-service: kein Aufruf");
            return true;
        }
        return false;
    }

    /** Die Engine speichert {@code angebotspositionen} als JSON-String; beides wird akzeptiert. */
    private ObjectNode alsObjekt(JsonNode wert) {
        try {
            JsonNode node = wert.isTextual() ? objectMapper.readTree(wert.asText()) : wert;
            if (node instanceof ObjectNode objekt) {
                return objekt.deepCopy();
            }
        } catch (IOException e) {
            throw ProcessApiException.ungueltig("angebotspositionen ist kein gueltiges JSON: " + e.getMessage());
        }
        throw ProcessApiException.ungueltig("angebotspositionen muss ein JSON-Objekt sein.");
    }
}
