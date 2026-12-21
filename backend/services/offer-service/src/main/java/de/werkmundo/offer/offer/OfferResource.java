package de.werkmundo.offer.offer;

import de.werkmundo.offer.offer.dto.*;
import de.werkmundo.offer.processengine.ProcessEngineClient;
import de.werkmundo.offer.processengine.ProcessEngineException;
import io.quarkus.security.Authenticated;
import io.quarkus.security.ForbiddenException;
import jakarta.annotation.security.PermitAll;

import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.validation.Valid;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.jboss.logging.Logger;

import java.util.Map;

/**
 * REST-Ressource zur Verwaltung von Angeboten.
 *
 * Stellt Endpunkte zum Erstellen und Abrufen von Angeboten bereit.
 */
@Path("/")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Authenticated
public class OfferResource {

    private static final Logger LOG = Logger.getLogger(OfferResource.class);

    @Inject
    OfferService offerService;

    @Inject
    ProcessEngineClient processEngineClient;

    @Inject
    de.werkmundo.offer.processengine.EntwurfUebergabe entwurfUebergabe;

    @Inject
    io.quarkus.security.identity.SecurityIdentity securityIdentity;

    @Inject
    JsonWebToken jwt;

    @Context
    HttpHeaders httpHeaders;

    /** Header, über den ein technischer Caller (Rolle process-engine) den Ziel-Handwerker angibt. */
    private static final String HANDWERKER_HEADER = "X-Handwerker-Id";
    /** Client-Rolle, die einen technischen Service-Aufruf (z.B. PE/ai-service) kennzeichnet. */
    private static final String TECHNICAL_ROLE = "process-engine";

    /**
     * Erstellt ein neues Angebot auf Basis der übergebenen Daten.
     *
     * @param request Anfrageobjekt mit den Daten zur Angebotserstellung
     * @return HTTP-Response mit dem erzeugten Angebot und Statuscode 201
     */
    @POST
    @Path("/offers")
    @RolesAllowed({"OWNER"})
    public Response createOffer(@Valid CreateOfferRequest request) {
        String userID = jwt.getSubject();
        OfferResponse response = offerService.createOffer(request, userID);

        return Response.status(201)
                .entity(response)
                .build();
    }

    /**
     * Speichert einen Angebotsentwurf ohne Kunden und ohne Start des PE-Flows.
     */
    @POST
    @Path("/offers/drafts")
    @RolesAllowed({"OWNER"})
    public Response saveDraft(@Valid SaveOfferDraftRequest request) {
        OfferResponse response = offerService.saveDraft(request, jwt.getSubject());
        return Response.status(201)
                .entity(response)
                .build();
    }

    @POST
    @Path("/offers/{businessKey}/duplicate")
    @Consumes(MediaType.WILDCARD)
    @RolesAllowed({"OWNER"})
    public Response duplicateOffer(@PathParam("businessKey") String businessKey) {
        OfferResponse response = offerService.duplicateOffer(businessKey, jwt.getSubject());
        return Response.status(201)
                .entity(response)
                .build();
    }

    /**
     * Verarbeitet das KI-Ergebnis für ein bestimmtes Angebot, adressiert über den
     * businessKey.
     *
     * @param businessKey Business-Key des Angebots (von der Process Engine bekannt)
     * @param request     Anfrageobjekt mit dem KI-Ergebnis
     * @return HTTP-Response mit Statuscode 200 bei Erfolg
     */
    @POST
    @Path("/angebote/{businessKey}/ki-ergebnis")
    @Authenticated   // statt @RolesAllowed("OWNER"): technischer Caller (PE) wird in resolveHandwerkerId() geprüft
    public Response processAiResult(@PathParam("businessKey") String businessKey, @Valid OfferChangesRequest request) {
        String userId = resolveHandwerkerId();
        Offer offer = offerService.findOwnOfferOrThrow(businessKey, userId);

        offerService.initializeOrUpdateOfferFromAiOrFrontend(offer.businessKey, request);

        return Response.status(200).build();
    }

    /** Body von {@code POST /angebote/{businessKey}/entwurf}: KI-Ergebnis oder {@code null}. */
    public record AngebotsentwurfRequest(de.werkmundo.offer.ai.AiAnalyzeResult angebotspositionen) {
    }

    /**
     * BPMN 02 "Angebotsentwurf erstellen" bzw. "Leeren Angebotsentwurf erstellen" (Aufruf der
     * Process Engine über die process-api, Rolle {@code process-engine} + {@code X-Handwerker-Id}).
     *
     * <p>Legt den Entwurf wie im Direktmodus an (Status ENTWURF, KI-Positionen mit Katalogpreisen
     * und Arbeitszeit). Wartet der Request "Angebot erstellen" des Handwerkers noch, übernimmt er
     * das Anlegen mit seinem Token (Stundensatz und Katalog des Handwerkers); sonst legt dieser
     * Aufruf den Entwurf selbst an.
     *
     * @return 204
     */
    @POST
    @Path("/angebote/{businessKey}/entwurf")
    @Authenticated
    public Response angebotsentwurfAnlegen(@PathParam("businessKey") String businessKey,
                                           AngebotsentwurfRequest request) {
        if (!hasTechnicalRole()) {
            throw new ForbiddenException("Nur für die Process Engine (Rolle " + TECHNICAL_ROLE + ").");
        }
        offerService.findOwnOfferOrThrow(businessKey, resolveHandwerkerId());
        var kiErgebnis = request == null ? null : request.angebotspositionen();
        if (!entwurfUebergabe.uebergeben(businessKey, kiErgebnis)) {
            offerService.entwurfAnlegen(businessKey, kiErgebnis);
        }
        return Response.noContent().build();
    }

    /**
     * Verarbeitet die Änderungen des Handwerkers im Frontend für ein bestimmtes
     * Angebot.
     *
     * @param id      ID des Angebots
     * @param request Anfrageobjekt mit dem KI-Ergebnis
     * @return HTTP-Response mit Statuscode 200 bei Erfolg
     */
    @POST
    @Path("/angebote/{businessKey}/positionen")
    @RolesAllowed({"OWNER"})
    public Response processOfferChanges(@PathParam("businessKey") String businessKey, @Valid OfferChangesRequest request) {
        String userId = jwt.getSubject();
        Offer offer = offerService.findOwnOfferOrThrow(businessKey, userId);

        offerService.initializeOrUpdateOfferFromAiOrFrontend(offer.businessKey, request);

        return Response.status(200).build();
    }

    /**
     * Verarbeitet die manuell eingetragene Arbeitsdauer des Handwerkers.
     * Legt ggf. eine Arbeitszeit-Position an und informiert die Process Engine.
     *
     * @param id      ID des Angebots (muss im Status KI_FERTIG sein)
     * @param request Arbeitsstunden-Eingabe des Handwerkers
     * @return HTTP-Response 200 mit dem aktualisierten Angebot
     */
    @POST
    @Path("/angebote/{businessKey}/arbeitsstunden")
    @RolesAllowed({"OWNER"})
    public Response setArbeitsstunden(@PathParam("businessKey") String businessKey, @Valid SetArbeitsstundenRequest request) {
        String userId = jwt.getSubject();
        OfferResponse response = offerService.setArbeitsstunden(businessKey, userId, request);
        return Response.ok(response).build();
    }

    /**
     * Gibt eine Liste aller Angebote zurück, sortiert nach Erstellungsdatum
     * absteigend (neueste zuerst).
     *
     * @return HTTP-Response mit Statuscode 200 und der Liste aller Angebote
     */
    @GET
    @Path("/offers")
    @RolesAllowed({"OWNER"})
    public Response getAllOffers() {
        String userID = jwt.getSubject();
        return Response.ok(offerService.getAllOffersSorted(userID)).build();
    }

    /**
     * Gibt das Angebot mit der angegebenen ID zurück, falls es existiert.
     *
     * @param id ID des gesuchten Angebots
     * @return HTTP-Response mit Statuscode 200 und dem gefundenen Angebot, oder
     *         Statuscode 404
     */
    @GET
    @Path("/offers/{businessKey}")
    @RolesAllowed({"OWNER", TECHNICAL_ROLE})
    public Response getOfferById(@PathParam("businessKey") String businessKey) {
        String userId = resolveHandwerkerId();
        // OS-2: Laden + DTO-Mapping laufen in der @Transactional-Service-Methode,
        // damit die Lazy-Collections innerhalb einer aktiven Session initialisiert werden.
        OfferResponse response = offerService.getOfferByBusinessKey(businessKey, userId);
        if (response == null) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        return Response.ok(response).build();
    }

    /**
     * Ruft die Daten für die öffentliche Angebotsansicht ab.
     * Authentifizierung ist hier absichtlich deaktiviert (PermitAll).
     *
     * @param token Der sichere Annahme-Token
     * @return Das Angebot als DTO
     */
    @GET
    @Path("/angebote/annahme/{token}")
    @PermitAll
    public Response getPublicOffer(@PathParam("token") String token) {
        OfferResponse offer = offerService.getPublicOffer(token);

        if (!java.util.Set.of(
                "VERSENDET", "ANGENOMMEN", "ABGELEHNT", "AENDERUNG_GEWUENSCHT"
        ).contains(offer.status)) {
            throw new jakarta.ws.rs.NotFoundException("Angebot nicht verfügbar.");
        }

        var positions = offer.positions == null
                ? java.util.List.<PublicOfferPosition>of()
                : offer.positions.stream()
                        .map(position -> new PublicOfferPosition(
                                position.bezeichnung,
                                position.menge == null ? "" : position.menge.toString(),
                                position.einheit,
                                position.positionsPreis))
                        .toList();

            return Response.ok(new PublicOffer(
                        offer.offerNumber, offer.title, offer.status, positions,
                        offer.dispatchCompanyEmail, offer.dispatchCompanyPhone))
                .header("Cache-Control", "no-store")
                .build();
    }

        public record PublicOffer(
            String offerNumber,
            String title,
            String status,
            java.util.List<PublicOfferPosition> positions,
            String companyEmail,
            String companyPhoneNumber) {
    }

    public record PublicOfferPosition(
            String bezeichnung,
            String menge,
            String einheit,
            java.math.BigDecimal positionsPreis) {
    }

    /**
     * Endpunkt zur Annahme oder Ablehnung eines Angebots durch den Kunden über
     * einen Token.
     * Dieser Endpunkt ist öffentlich zugänglich.
     *
     * @param token Der eindeutige Annahme-Token des Angebots
     * @param request Die Kundenentscheidung (angenommen / abgelehnt)
     * @return HTTP-Response 200 mit Bestätigungsantwort oder Fehlermeldung
     */
    @POST
    @Path("/angebote/annahme/{token}")
    @PermitAll
    public Response acceptOrRejectOffer(@PathParam("token") String token, @Valid OfferAcceptanceRequest request) {
        OfferAcceptanceResponse response = offerService.acceptOrRejectOffer(token, request);
        return Response.ok(response).build();
    }

    /**
     * Endpunkt zur Annahme eines Angebots durch den Handwerker nach KI-Durchlauf.
     * Dieser Endpunkt ist öffentlich zugänglich.
     *
     * @param id Angebots-ID des angenommenen Angebots
     * @return HTTP-Response mit "204 No Content status code" im Happy Path oder
     *         alternativ eine Fehlermeldung
     */
    @POST
    @Path("/offers/{businessKey}/review/approve")
    @Consumes(MediaType.WILDCARD)
    @Produces(MediaType.APPLICATION_JSON)
    @RolesAllowed({"OWNER"})
    public Response acceptAiResult(@PathParam("businessKey") String businessKey) {
        String userId = jwt.getSubject();
        offerService.acceptAiResult(businessKey, userId);
        return Response.noContent().build();
    }


    /**
     * Setzt den Status eines Angebots auf VERSANDBEREIT.
     * Wird vom invoice-service aufgerufen, nachdem das PDF-Angebot erfolgreich erstellt wurde.
     *
     * @param businessKey Business-Key des Angebots
     * @return HTTP-Response mit Statuscode 200 bei Erfolg
     */
    @POST
    @Path("/angebote/{businessKey}/versandbereit")
    @Consumes(MediaType.WILDCARD)
    public Response setStatusVersandbereit(@PathParam("businessKey") String businessKey) {
        offerService.setStatusVersandbereit(businessKey);
        return Response.ok().build();
    }

    /**
     * Setzt den Status eines Angebots auf VERSENDET.
     * Wird vom invoice-service aufgerufen, nachdem das Angebot erfolgreich versendet wurde.
     *
     * @param businessKey Business-Key des Angebots
     * @return HTTP-Response mit Statuscode 200 bei Erfolg
     */
    @POST
    @Path("/angebote/{businessKey}/versendet")
    @Consumes(MediaType.WILDCARD)
    public Response setStatusVersendet(@PathParam("businessKey") String businessKey) {
        offerService.setStatusVersendet(businessKey);
        return Response.ok().build();
    }

    @POST
    @Path("/offers/{businessKey}/mail-dispatch-number")
    @Consumes(MediaType.WILDCARD)
    @Produces(MediaType.APPLICATION_JSON)
    @RolesAllowed("OWNER")
    public Response reserveMailDispatchNumber(
            @PathParam("businessKey") String businessKey,
            @jakarta.ws.rs.QueryParam("replaceOriginal") boolean replaceOriginal) {
        return Response.ok(offerService.reserveMailDispatchNumber(
                businessKey, jwt.getSubject(), replaceOriginal)).build();
    }

    @POST
    @Path("/offers/{businessKey}/mail-dispatch-confirmation")
    @Consumes(MediaType.APPLICATION_JSON)
    @RolesAllowed("OWNER")
    public Response confirmMailDispatch(
            @PathParam("businessKey") String businessKey,
            @Valid DispatchContact contact) {
        boolean confirmed = offerService.confirmMailDispatch(
                businessKey,
                jwt.getSubject(),
                contact == null ? null : contact.companyEmail(),
                contact == null ? null : contact.companyPhoneNumber(),
                contact == null ? null : contact.snapshotReference(),
                contact != null && contact.replaceOriginal(),
                contact != null && contact.externalShare());

        // BPMN 02 "Angebotsentwurf prüfen": Angebot ist versendet. Gesendet wird nur, wenn eine
        // Instanz darauf wartet (nicht bei Kopien oder erneutem Versand).
        try {
            processEngineClient.sendAngebotspruefergebnis(businessKey, "BESTAETIGT");
        } catch (Exception e) {
            LOG.errorf(e, "Angebot %s ist versendet, aber angebotspruefergebnisEingegangen konnte nicht an "
                    + "die Process Engine gesendet werden.", businessKey);
        }

        if (!confirmed) {
            return Response.status(Response.Status.CONFLICT)
                    .entity(Map.of("message",
                            "Das neue Angebot wurde versendet. Das Ursprungsangebot konnte nicht als ersetzt markiert werden."))
                    .build();
        }
        return Response.noContent().build();
    }

    public record DispatchContact(
            @jakarta.validation.constraints.Email
            @jakarta.validation.constraints.Size(max = 254) String companyEmail,
            @jakarta.validation.constraints.Size(max = 40)
            @jakarta.validation.constraints.Pattern(regexp = "[+0-9 ()/\\-.]+") String companyPhoneNumber,
            String snapshotReference,
            boolean replaceOriginal,
            boolean externalShare) {
    }


    /**
     * Ändert den Status eines Angebots manuell durch den Handwerker.
     * Dies ist nur erlaubt, wenn das Angebot bereits versendet wurde (Status VERSENDET).
     * Erlaubte Zielstatus sind ANGENOMMEN oder ABGELEHNT.
     *
     * @param businessKey Business-Key des Angebots
     * @param request     Request-DTO mit dem gewünschten Zielstatus
     * @return HTTP-Response 200 bei Erfolg
     */
    @PUT
    @Path("/offers/{businessKey}/status")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    @RolesAllowed({"OWNER"})
    public Response updateOfferStatusManually(
            @PathParam("businessKey") String businessKey,
            @Valid UpdateOfferStatusRequest request) {

        String userId = jwt.getSubject();
        offerService.updateOfferStatusManually(businessKey, request.status, userId);

        return Response.ok(Map.of(
                "businessKey", businessKey,
                "status", request.status,
                "userId", userId
        )).build();
    }


    @PUT
    @Path("/offers/{businessKey}/draft-positions")
    @RolesAllowed("OWNER")
    public Response updateDraftPositions(
            @PathParam("businessKey") String businessKey,
            @Valid UpdateDraftPositionsRequest request) {

        if (request == null) {
            throw new BadRequestException(
                    "Ein Anfrageinhalt ist erforderlich");
        }

        OfferResponse response = offerService.updateDraftPositions(
                businessKey,
                jwt.getSubject(),
                request
        );

        return Response.ok(response).build();
    }

    @PUT
    @Path("/offers/{businessKey}/title")
    @RolesAllowed("OWNER")
    public Response updateDraftTitle(
            @PathParam("businessKey") String businessKey,
            @Valid UpdateOfferTitleRequest request) {
        if (request == null) {
            throw new BadRequestException("Ein Anfrageinhalt ist erforderlich");
        }
        OfferResponse response = offerService.updateDraftTitle(
                businessKey,
                jwt.getSubject(),
                request);
        return Response.ok(response).build();
    }



    @PUT
    @Path("/offers/{businessKey}/customer")
    @RolesAllowed("OWNER")
    public Response assignCustomer(
            @PathParam("businessKey") String businessKey,
            @Valid AssignOfferCustomerRequest request) {

        if (request == null) {
            throw new BadRequestException(
                    "Ein Anfrageinhalt ist erforderlich");
        }

        OfferResponse response = offerService.assignCustomer(
                businessKey,
                jwt.getSubject(),
                request.customerId()
        );

        return Response.ok(response).build();
    }


    /**
     * Liefert die Handwerker-ID (= ownerId des Angebots).
     *
     * <p>Normalfall (User-Login): die Keycloak-ID des eingeloggten Handwerkers ({@code jwt.getSubject()}).
     *
     * <p>Technischer Caller (PE/ai-service, Rolle {@code process-engine}): hat KEIN User-Token mit dem
     * Handwerker als Subject, sondern ein technisches Token. Der Ziel-Handwerker kommt daher über den
     * Header {@code X-Handwerker-Id}. Dieser Header wird NUR vertraut, wenn der Caller die Rolle
     * {@code process-engine} trägt — sonst könnte jeder eine fremde Handwerker-ID vortäuschen.
     * (Gleiches Muster wie catalog-service {@code MaterialResource.ownerId()}.)
     */
    private String resolveHandwerkerId() {
        if (hasTechnicalRole()) {
            String handwerkerId = httpHeaders.getHeaderString(HANDWERKER_HEADER);
            if (handwerkerId != null && !handwerkerId.isBlank()) {
                return handwerkerId;
            }
            throw new BadRequestException(
                    "Header " + HANDWERKER_HEADER + " fehlt für technischen Aufruf (Rolle "
                            + TECHNICAL_ROLE + ").");
        }

        String subject = jwt.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new NotAuthorizedException("Missing JWT subject");
        }
        return subject;
    }

    /**
     * Prüft, ob das Token die Rolle {@code process-engine} trägt. Sie ist eine catalog-Client-Rolle
     * und liegt daher unter {@code resource_access.catalog.roles} (NICHT realm_access und NICHT im
     * offer-service-Role-Claim-Path), darum wird sie hier direkt aus dem Claim gelesen.
     */
    private boolean hasTechnicalRole() {
        // Realm-Rolle process-engine (Service-Account des Keycloak-Clients process-api)
        if (securityIdentity != null && securityIdentity.hasRole(TECHNICAL_ROLE)) {
            return true;
        }
        Object resourceAccess = jwt.getClaim("resource_access");
        if (!(resourceAccess instanceof JsonObject ra)) {
            return false;
        }
        JsonObject catalog = ra.getJsonObject("catalog");
        if (catalog == null) {
            return false;
        }
        JsonArray roles = catalog.getJsonArray("roles");
        if (roles == null) {
            return false;
        }
        for (JsonValue role : roles) {
            if (role.getValueType() == JsonValue.ValueType.STRING
                    && TECHNICAL_ROLE.equals(((jakarta.json.JsonString) role).getString())) {
                return true;
            }
        }
        return false;
    }

}
