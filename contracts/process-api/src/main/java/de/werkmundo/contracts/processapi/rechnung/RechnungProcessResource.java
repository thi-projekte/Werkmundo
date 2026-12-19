package de.werkmundo.contracts.processapi.rechnung;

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

import java.util.Map;

/**
 * BPMN 06 Rechnungsstellung → offer-service (Rechnungen liegen im offer-service).
 */
@Path("/process-api/rechnungen")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class RechnungProcessResource {

    private static final Logger LOG = Logger.getLogger(RechnungProcessResource.class);
    private static final String RECHNUNG_ABGELEHNT = "RECHNUNGSENTWURF_ABGELEHNT";

    @Inject
    BackendClient backend;

    public record RechnungsentwurfRequest(String businessKey, String handwerkerId) {
    }

    /**
     * 06 „Rechnungsentwurf aus Angebot erstellen“ → offer-service {@code POST /rechnungen/{businessKey}/erstellen}.
     * Gibt es den Entwurf schon (Handwerker hat die Rechnung angelegt), bleibt er unverändert. Antwort 204;
     * die {@code rechnungsnummer} kommt später mit der Nachricht {@code rechnungspruefergebnisEingegangen}.
     */
    @POST
    @Path("/rechnungsentwurf")
    public Response rechnungsentwurf(RechnungsentwurfRequest request) {
        Pflichtfeld.objekt(request, "body");
        String businessKey = Pflichtfeld.text(request.businessKey(), "businessKey");
        String handwerkerId = Pflichtfeld.text(request.handwerkerId(), "handwerkerId");
        LOG.infof("BPMN -> process-api rechnungen/rechnungsentwurf (businessKey=%s)", businessKey);

        if (backend.istStub(Backend.OFFER_SERVICE)) {
            LOG.info("STUB offer-service: kein Aufruf");
            return Response.noContent().build();
        }
        backend.post(Backend.OFFER_SERVICE, "/rechnungen/" + BackendClient.segment(businessKey) + "/erstellen",
                        Map.of(), Map.of("X-Handwerker-Id", handwerkerId))
                .pruefen(RECHNUNG_ABGELEHNT);
        return Response.noContent().build();
    }
}
