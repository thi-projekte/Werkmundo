package de.werkmundo.offer.invoice;

import de.werkmundo.offer.invoice.dto.CreateInvoiceRequest;
import de.werkmundo.offer.invoice.dto.InvoiceResponse;
import de.werkmundo.offer.offer.OfferService;
import de.werkmundo.offer.processengine.ProcessEngineClient;
import io.quarkus.security.Authenticated;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.jboss.logging.Logger;
import jakarta.ws.rs.PUT;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * REST-Ressource zur Verwaltung von Rechnungen.
 *
 * <p>Stellt Endpunkte zum Erstellen und Abrufen von Rechnungen bereit.
 * PDF-Rendering übernimmt der invoice-service — dieser Endpunkt erzeugt nur den Datensatz.
 */
@Path("/rechnungen")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Authenticated
public class InvoiceResource {

    @Inject
    InvoiceService invoiceService;

    @Inject
    OfferService offerService;

    @Inject
    JsonWebToken jwt;

    @Inject
    ProcessEngineClient processEngineClient;

    private static final Logger LOG = Logger.getLogger(InvoiceService.class);

    /**
     * Erstellt eine neue Rechnung aus einem Angebot mit Status ANGENOMMEN.
     *
     * @param request Anfrageobjekt mit businessKey
     * @return HTTP 201 mit der erzeugten Rechnung, oder 404/409 bei Fehlern
     */
    @POST
    @RolesAllowed({"OWNER"})
    public Response createInvoice(@Valid CreateInvoiceRequest request) {
        String userId = jwt.getSubject();
        offerService.findOwnOfferOrThrow(request.businessKey, userId);

        InvoiceResponse response = invoiceService.createInvoice(request);
        // BPMN 06 "Auftragsabschluss empfangen": Der Handwerker erstellt die Rechnung, der Auftrag
        // ist also ausgeführt. Gesendet wird nur, wenn eine Instanz darauf wartet.
        try {
            processEngineClient.sendAuftragsabschluss(request.businessKey);
        } catch (Exception e) {
            LOG.errorf(e, "Rechnung für %s ist erstellt, aber auftragsabschlussEingegangen konnte nicht an die "
                    + "Process Engine gesendet werden.", request.businessKey);
        }
        return Response.status(Response.Status.CREATED)
                .entity(response)
                .build();
    }

    /**
     * Gibt eine Liste aller Rechnungen zurück, sortiert nach Erstellungsdatum absteigend.
     *
     * @return HTTP 200 mit der Liste aller Rechnungen
     */
    @GET
    @RolesAllowed({"OWNER"})
    public Response getAllInvoices() {
        String userId = jwt.getSubject();
        List<InvoiceResponse> invoices = invoiceService.getAllInvoicesSorted(userId);
        return Response.ok(invoices).build();
    }

    public record PositionsRequest(List<InvoiceService.PositionInput> positions,
            InvoiceDetails details,
            InvoiceResponse.KundendatenSnapshot kundendaten,
            String projectName,
            de.werkmundo.offer.common.Discount discount,
            CashDiscount cashDiscount) {

        public PositionsRequest(List<InvoiceService.PositionInput> positions, InvoiceDetails details,
                InvoiceResponse.KundendatenSnapshot kundendaten) {
            this(positions, details, kundendaten, null, null, null);
        }

        public PositionsRequest(List<InvoiceService.PositionInput> positions, InvoiceDetails details,
                InvoiceResponse.KundendatenSnapshot kundendaten, String projectName) {
            this(positions, details, kundendaten, projectName, null, null);
        }

        public PositionsRequest(List<InvoiceService.PositionInput> positions, InvoiceDetails details,
                InvoiceResponse.KundendatenSnapshot kundendaten,
                de.werkmundo.offer.common.Discount discount, CashDiscount cashDiscount) {
            this(positions, details, kundendaten, null, discount, cashDiscount);
        }
    }

    public record ProjectNameRequest(@NotNull @Size(max = 255) String projectName) {}

    @PUT
    @Path("/{id}/positions")
    @RolesAllowed("OWNER")
    public InvoiceResponse savePositions(@PathParam("id") Long id, PositionsRequest request) {
        return invoiceService.savePositions(
                id, jwt.getSubject(), request == null ? null : request.positions(),
                request == null ? null : request.details(),
                request == null ? null : request.kundendaten(),
                request == null ? null : request.projectName(),
                request == null ? null : request.discount(),
                request == null ? null : request.cashDiscount());
    }

    @PUT
    @Path("/{id}/project-name")
    @RolesAllowed("OWNER")
    public InvoiceResponse updateProjectName(
            @PathParam("id") Long id,
            @Valid ProjectNameRequest request) {
        if (request == null) {
            throw new jakarta.ws.rs.BadRequestException("Ein Anfrageinhalt ist erforderlich.");
        }
        return invoiceService.updateProjectName(id, jwt.getSubject(), request.projectName());
    }

    @POST
    @Path("/{id}/prepare-send")
    @RolesAllowed("OWNER")
    public InvoiceResponse prepareSending(@PathParam("id") Long id, PositionsRequest request) {
        // Eigene Transaktion: Korrekturen bleiben auch bei fehlgeschlagener Prüfung gespeichert.
        invoiceService.saveForPreparation(id, jwt.getSubject(), request == null ? null : request.positions(),
                request == null ? null : request.details(),
                request == null ? null : request.kundendaten(),
                request == null ? null : request.projectName(),
                request == null ? null : request.discount(),
                request == null ? null : request.cashDiscount());
        return invoiceService.prepareSending(id, jwt.getSubject());
    }

    @POST
    @Path("/{id}/mark-sent")
    @RolesAllowed("OWNER")
    public InvoiceResponse markSent(@PathParam("id") Long id) {
        InvoiceResponse invoice = invoiceService.markSent(id, jwt.getSubject());
        // BPMN 06 "Rechnungsentwurf prüfen": Rechnung ist geprüft und versendet. Gesendet wird nur,
        // wenn eine Instanz darauf wartet. Ein PE-Fehler darf die Rechnung nicht zurückrollen.
        try {
            processEngineClient.sendRechnungspruefergebnis(invoice.offerBusinessKey, "BESTAETIGT",
                    invoice.rechnungsnummer);
        } catch (Exception e) {
            LOG.errorf(e, "Rechnung %s ist versendet, aber rechnungspruefergebnisEingegangen konnte nicht an "
                    + "die Process Engine gesendet werden.", id);
        }
        return invoice;
    }

    /**
     * Gibt die Rechnung mit der angegebenen internen ID zurück.
     *
     * Für den normalen Frontend-Einsatz wird {@code GET /angebot/{businessKey}}
     * bevorzugt, da das Frontend in der Regel keinen Zugriff auf interne DB-IDs hat.
     *
     * @param id interne DB-ID der gesuchten Rechnung
     * @return HTTP 200 mit der Rechnung inkl. Positionen, oder 404 wenn nicht gefunden
     */
    @GET
    @Path("/{id}")
    @RolesAllowed({"OWNER"})
    public Response getInvoiceById(@PathParam("id") Long id) {
        String userId = jwt.getSubject();
        InvoiceResponse response = invoiceService.getInvoiceById(id);
        offerService.findOwnOfferOrThrow(response.offerBusinessKey, userId);
        return Response.ok(response).build();
    }

    /**
     * Gibt die Rechnung zum zugehörigen Angebot anhand des businessKeys zurück.
     *
     * Dies ist der bevorzugte Endpunkt für das Frontend, da das Frontend
     * ausschließlich mit dem businessKey des Angebots arbeitet.
     *
     * @param businessKey businessKey des Angebots
     * @return HTTP 200 mit der Rechnung, oder 404 wenn keine Rechnung für dieses Angebot existiert
     */
    @GET
    @Path("/angebot/{businessKey}")
    @RolesAllowed({"OWNER"})
    public Response getInvoiceByOfferBusinessKey(@PathParam("businessKey") String businessKey) {
        String userId = jwt.getSubject();
        offerService.findOwnOfferOrThrow(businessKey, userId);
        InvoiceResponse response = invoiceService.getInvoiceByOfferBusinessKey(businessKey);
        return Response.ok(response).build();
    }

    /**
     * Erstellt den Rechnungsentwurf für ein angenommenes Angebot (BPMN 06
     * "Rechnungsentwurf aus Angebot erstellen", Aufruf über die process-api).
     *
     * <p>Gibt es schon einen Entwurf (der Handwerker hat die Rechnung im Frontend angelegt),
     * kommt dieser zurück. Die Rechnungsnummer wird erst bei der Prüfung ({@code prepare-send})
     * vergeben und kommt mit der Nachricht {@code rechnungspruefergebnisEingegangen} zur Engine.
     *
     * @param businessKey businessKey des Angebots
     * @return HTTP 200 mit dem Rechnungsentwurf
     */
    @POST
    @Path("/{businessKey}/erstellen")
    @Consumes(MediaType.WILDCARD)
    @Authenticated
    public Response createInvoiceForPe(@PathParam("businessKey") String businessKey) {
        LOG.info("Endpunkt /rechnungen/" + businessKey + "/erstellen wurde aufgerufen");
        CreateInvoiceRequest request = new CreateInvoiceRequest();
        request.businessKey = businessKey;
        return Response.ok(invoiceService.createInvoice(request)).build();
    }
}
