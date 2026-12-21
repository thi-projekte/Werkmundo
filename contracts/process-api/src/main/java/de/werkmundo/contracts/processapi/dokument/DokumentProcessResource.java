package de.werkmundo.contracts.processapi.dokument;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import de.werkmundo.contracts.processapi.common.Backend;
import de.werkmundo.contracts.processapi.common.BackendAntwort;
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

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.util.Map;

/**
 * BPMN 04 und 05 → invoice-service (Dokumente, Mailversand).
 */
@Path("/process-api/dokumente")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class DokumentProcessResource {

    private static final Logger LOG = Logger.getLogger(DokumentProcessResource.class);
    private static final String VERSAND_ABGELEHNT = "DOKUMENTVERSAND_ABGELEHNT";

    /** Werte wie das Enum {@code DocumentType} im invoice-service. */
    public enum DocumentType { OFFER, INVOICE }

    @Inject
    BackendClient backend;

    @Inject
    ObjectMapper objectMapper;

    @ConfigProperty(name = "process-api.frontend-url")
    String frontendUrl;

    /**
     * @param businessKey  Business Key der Prozessinstanz
     * @param handwerkerId Eigentümer der Dokumente (Header {@code X-Handwerker-Id})
     * @param documentType {@code OFFER} (aus 01) oder {@code INVOICE} (aus 06)
     */
    public record DokumentVersandRequest(String businessKey, String handwerkerId, String documentType) {
    }

    public record AngebotserinnerungRequest(String businessKey, String customerId) {
    }

    /**
     * 04 „Dokument an Kunden senden“ → invoice-service.
     * <ol>
     *   <li>{@code GET /documents/{offers|invoices}/{businessKey}/send-attempts}: Gibt es schon einen
     *       Versuch mit {@code result = SENT} (der Handwerker hat im Frontend versendet), ist der Schritt erledigt.</li>
     *   <li>Sonst {@code POST /documents/{offers|invoices}/{businessKey}/share}. Beim Angebot mit dem
     *       Annahme-Link aus dem {@code annahmeToken} des offer-service. Voraussetzung: Das PDF ist erzeugt.</li>
     * </ol>
     */
    @POST
    @Path("/versand")
    public Response versand(DokumentVersandRequest request) {
        Pflichtfeld.objekt(request, "body");
        String businessKey = Pflichtfeld.text(request.businessKey(), "businessKey");
        String handwerkerId = Pflichtfeld.text(request.handwerkerId(), "handwerkerId");
        DocumentType documentType = documentType(Pflichtfeld.text(request.documentType(), "documentType"));
        LOG.infof("BPMN -> process-api dokumente/versand (businessKey=%s, documentType=%s)", businessKey, documentType);

        if (backend.istStub(Backend.INVOICE_SERVICE)) {
            LOG.info("STUB invoice-service: kein Versand");
            return Response.noContent().build();
        }

        Map<String, String> header = Map.of("X-Handwerker-Id", handwerkerId);
        String pfad = "/documents/" + (documentType == DocumentType.OFFER ? "offers" : "invoices") + "/"
                + BackendClient.segment(businessKey);
        if (schonVersendet(pfad, header)) {
            LOG.infof("Dokument %s %s ist schon versendet, nichts zu tun.", documentType, businessKey);
            return Response.noContent().build();
        }
        Map<String, Object> body = Map.of();
        if (documentType == DocumentType.OFFER) {
            JsonNode offer = ladeAngebot(businessKey, header);
            if (offer.path("releasedForExternalSharing").asBoolean(false)) {
                LOG.infof("Angebot %s ist für externen Versand freigegeben.", businessKey);
                return Response.noContent().build();
            }
            body = Map.of("accessLink", frontendUrl.replaceAll("/+$", "") + "/angebote/annahme/"
                    + Pflichtfeld.text(offer.path("annahmeToken").asText(null), "annahmeToken (offer-service)"));
        }
        backend.post(Backend.INVOICE_SERVICE, pfad + "/share", body, header).pruefen(VERSAND_ABGELEHNT);
        return Response.noContent().build();
    }

    /**
     * 05 „Angebotserinnerung an Kunden senden“. Der invoice-service hat noch keine Erinnerungs-Mail,
     * darum ohne Backend-Aufruf (TODO invoice-service).
     */
    @POST
    @Path("/erinnerung")
    public Response erinnerung(AngebotserinnerungRequest request) {
        Pflichtfeld.objekt(request, "body");
        String businessKey = Pflichtfeld.text(request.businessKey(), "businessKey");
        LOG.infof("BPMN -> process-api dokumente/erinnerung (businessKey=%s): STUB, invoice-service hat "
                + "noch keine Erinnerungs-Mail", businessKey);
        return Response.noContent().build();
    }

    private boolean schonVersendet(String pfad, Map<String, String> header) {
        BackendAntwort antwort = backend.get(Backend.INVOICE_SERVICE, pfad + "/send-attempts", header);
        if (antwort.status() == 404) {
            return false;
        }
        antwort.pruefen(VERSAND_ABGELEHNT);
        try {
            for (JsonNode versuch : objectMapper.readTree(antwort.body())) {
                if ("SENT".equals(versuch.path("result").asText())) {
                    return true;
                }
            }
            return false;
        } catch (IOException e) {
            throw ProcessApiException.backendFehler(Backend.INVOICE_SERVICE, antwort.status(), antwort.body());
        }
    }

    private JsonNode ladeAngebot(String businessKey, Map<String, String> header) {
        if (backend.istStub(Backend.OFFER_SERVICE)) {
            throw ProcessApiException.ungueltig(
                    "Angebotsversand braucht den annahmeToken vom offer-service, OFFER_SERVICE_STUB ist aber an.");
        }
        BackendAntwort antwort = backend.get(Backend.OFFER_SERVICE, "/offers/" + BackendClient.segment(businessKey),
                header).pruefen(VERSAND_ABGELEHNT);
        try {
            return objectMapper.readTree(antwort.body());
        } catch (IOException e) {
            throw ProcessApiException.backendFehler(Backend.OFFER_SERVICE, antwort.status(), antwort.body());
        }
    }

    private static DocumentType documentType(String wert) {
        try {
            return DocumentType.valueOf(wert);
        } catch (IllegalArgumentException e) {
            throw ProcessApiException.ungueltig("documentType muss OFFER oder INVOICE sein, war: " + wert);
        }
    }
}
