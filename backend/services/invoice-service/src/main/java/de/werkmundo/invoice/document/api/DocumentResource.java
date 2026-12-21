package de.werkmundo.invoice.document.api;

import com.fasterxml.jackson.databind.JsonNode;
import de.werkmundo.invoice.document.application.port.DocumentPdfGenerator;
import de.werkmundo.invoice.document.application.port.DocumentSender;
import de.werkmundo.invoice.document.application.port.InvoicePdfGenerator;
import de.werkmundo.invoice.document.application.usecase.CreateOfferDocumentUseCase;
import de.werkmundo.invoice.document.application.usecase.CreateInvoiceDocumentUseCase;
import de.werkmundo.invoice.document.domain.Document;
import de.werkmundo.invoice.document.domain.DocumentMetadata;
import de.werkmundo.invoice.document.domain.DocumentRepository;
import de.werkmundo.invoice.document.domain.DocumentSendAttempt;
import de.werkmundo.invoice.document.domain.DocumentSnapshot;
import de.werkmundo.invoice.document.domain.DocumentType;
import de.werkmundo.invoice.document.domain.SendAttemptReservation;
import de.werkmundo.invoice.infrastructure.offer.OfferResponse;
import de.werkmundo.invoice.infrastructure.offer.OfferServiceClient;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.ServiceUnavailableException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Comparator;
import java.util.List;
import de.werkmundo.invoice.document.infrastructure.PostgresDocumentRepository;
import jakarta.annotation.security.PermitAll;
import java.net.URI;
import java.util.UUID;
import org.eclipse.microprofile.jwt.JsonWebToken;
import org.eclipse.microprofile.rest.client.inject.RestClient;

@Path("/documents")
@Produces(MediaType.APPLICATION_JSON)
@Authenticated
public class DocumentResource {
    private static final String APPLICATION_PDF = "application/pdf";
    private static final boolean EMPTY_OFFER_SEND_WORKAROUND_ENABLED = true;

    /** Realm-Rolle des Keycloak-Clients process-api (Aufrufe aus BPMN). */
    private static final String TECHNICAL_ROLE = "process-engine";
    private static final String HANDWERKER_HEADER = "X-Handwerker-Id";

    @Inject
    SecurityIdentity identity;

    @jakarta.ws.rs.core.Context
    jakarta.ws.rs.core.HttpHeaders httpHeaders;

    @Inject
    Instance<InvoicePdfGenerator> invoicePdfGenerator;

    @Inject
    Instance<DocumentPdfGenerator> documentPdfGenerator;

    @Inject
    Instance<DocumentRepository> repository;

    @Inject
    Instance<DocumentSender> documentSender;

    @Inject
    Instance<PostgresDocumentRepository> postgresDocuments;

    @Inject
    @RestClient
    Instance<OfferServiceClient> offerService;

    @Inject
    JsonWebToken jwt;

    @POST
    @Path("/invoices/{businessKey}/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(APPLICATION_PDF)
    public Response previewInvoiceDocument(
            @PathParam("businessKey") String businessKey,
            GenerateInvoiceRequest request) {
        requireReference(businessKey);

        if (request == null || request.rechnungsentwurf() == null) {
            throw new BadRequestException("Invoice draft is required");
        }
        if (!invoicePdfGenerator.isResolvable()) {
            throw new ServiceUnavailableException("Invoice PDF generation is not configured");
        }

        byte[] pdf = invoicePdfGenerator.get().generate(request.rechnungsentwurf());
        return Response.ok(pdf, APPLICATION_PDF)
                .header("Cache-Control", "private, no-store")
                .build();
    }

    @POST
    @Path("/invoices/{businessKey}/generate")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response generateInvoiceDocument(
            @PathParam("businessKey") String businessKey, GenerateInvoiceRequest request) {
        requireReference(businessKey);
        if (request == null || request.rechnungsentwurf() == null || !request.rechnungsentwurf().isObject()) {
            throw new BadRequestException("Invoice draft is required");
        }
        String recipientEmail = request.rechnungsentwurf().path("kundendaten").path("email").textValue();
        if (recipientEmail == null || recipientEmail.isBlank()) {
            throw new BadRequestException("Invoice draft with customer email is required");
        }
        if (!invoicePdfGenerator.isResolvable()) {
            throw new ServiceUnavailableException("Invoice PDF generation is not configured");
        }

        CreateInvoiceDocumentUseCase useCase =
                new CreateInvoiceDocumentUseCase(invoicePdfGenerator.get(), documentRepository());
        return created(useCase.execute(businessKey, ownerId(), request.rechnungsentwurf(), recipientEmail));
    }

    @POST
    @Path("/offers/{businessKey}/generate")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response generateOfferDocument(
            @PathParam("businessKey") String businessKey, GenerateOfferRequest request) {
        requireReference(businessKey);
        if (request == null || request.snapshot() == null) {
            throw new BadRequestException("Offer snapshot is required");
        }
        if (!EMPTY_OFFER_SEND_WORKAROUND_ENABLED && request.snapshot().items().isEmpty()) {
            throw new BadRequestException("Offer snapshot with positions is required");
        }
        if (request.recipientEmail() == null || request.recipientEmail().isBlank()) {
            throw new BadRequestException("Offer customer email is required");
        }
        ensureOfferDocumentCanBeGenerated(businessKey);
        if (!documentPdfGenerator.isResolvable()) {
            throw new ServiceUnavailableException("Document PDF generation is not configured");
        }

        CreateOfferDocumentUseCase useCase =
                new CreateOfferDocumentUseCase(documentPdfGenerator.get(), documentRepository());
        return created(useCase.execute(
                businessKey, ownerId(), request.customerId(), request.recipientEmail(), request.snapshot()));
    }

    @POST
    @Path("/offers/{businessKey}/preview")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(APPLICATION_PDF)
    public Response previewOfferDocument(
            @PathParam("businessKey") String businessKey, OfferPreviewRequest request) {
        requireReference(businessKey);
        if (request == null || request.snapshot() == null) {
            throw new BadRequestException("Offer snapshot is required");
        }
        if (!documentPdfGenerator.isResolvable()) {
            throw new ServiceUnavailableException("Document PDF generation is not configured");
        }

        byte[] pdf = documentPdfGenerator.get().generate(DocumentType.OFFER, request.snapshot());
        if (pdf == null || pdf.length == 0) {
            throw new IllegalStateException("Offer PDF generator returned no content");
        }
        String fileName = DocumentType.OFFER.fileName(businessKey).replaceAll("[^A-Za-z0-9_.-]", "_");
        return Response.ok(pdf, APPLICATION_PDF)
                .header("Content-Disposition", "inline; filename=\"" + fileName + "\"")
                .header("Cache-Control", "private, no-store")
                .build();
    }

    @GET
    public List<DocumentMetadata> listDocuments() {
        return documentRepository().findMetadataByOwner(ownerId());
    }

    @GET
    @Path("/{documentId}")
    public DocumentMetadata getDocumentMetadata(@PathParam("documentId") String documentId) {
        requireReference(documentId);
        return documentRepository().findMetadataByIdAndOwner(documentId, ownerId())
                .orElseThrow(() -> new NotFoundException("Document was not found"));
    }

    @GET
    @Path("/offers/{businessKey}")
    public DocumentMetadata getOfferDocumentMetadata(@PathParam("businessKey") String businessKey) {
        return findByReference(DocumentType.OFFER, businessKey);
    }

    @GET
    @Path("/offers/{businessKey}/send-attempts")
    public List<DocumentSendAttempt> getOfferSendAttempts(@PathParam("businessKey") String businessKey) {
        requireReference(businessKey);
        return documentRepository().findSendAttemptsByReferenceAndOwner(
                DocumentType.OFFER, businessKey, ownerId());
    }

    @GET
    @Path("/invoices/{businessKey}/send-attempts")
    public List<DocumentSendAttempt> getInvoiceSendAttempts(@PathParam("businessKey") String businessKey) {
        requireReference(businessKey);
        return documentRepository().findSendAttemptsByReferenceAndOwner(
                DocumentType.INVOICE, businessKey, ownerId());
    }

    @GET
    @Path("/{documentId}/pdf")
    @Produces(APPLICATION_PDF)
    public Response downloadDocumentPdf(
            @PathParam("documentId") String documentId,
            @QueryParam("inline") boolean inline) {
        requireReference(documentId);
        Document document = findDocument(documentId);
        return pdfResponse(document, inline);
    }

    @POST
    @Path("/offers/{businessKey}/share")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response shareOffer(
            @PathParam("businessKey") String businessKey,
            OfferShareRequest request) {
        requireReference(businessKey);
        if (request == null || request.accessLink() == null
                || request.accessLink().isBlank()) {
            throw new BadRequestException("Offer access link is required");
        }

        URI customerLink;
        try {
            customerLink = URI.create(request.accessLink());
        } catch (IllegalArgumentException exception) {
            throw new BadRequestException("Invalid offer access link");
        }

        if (customerLink.getHost() == null
                || !("http".equals(customerLink.getScheme()) || "https".equals(customerLink.getScheme()))
                || customerLink.getRawQuery() != null
                || customerLink.getRawFragment() != null
                || !customerLink.getPath().matches("/angebote/annahme/[^/]+")) {
            throw new BadRequestException("Invalid offer access link");
        }

        String storedDocumentId = request.documentId() == null || request.documentId().isBlank()
                ? findByReference(DocumentType.OFFER, businessKey).documentId()
                : request.documentId();
        Document document = findDocument(storedDocumentId);
        if (document.type() != DocumentType.OFFER || !businessKey.equals(document.referenceId())) {
            throw new NotFoundException("Offer document was not found");
        }
        String sentDocumentId = sentDocumentId(businessKey);
        if (sentDocumentId != null && !sentDocumentId.equals(storedDocumentId)) {
            throw new WebApplicationException(
                    "A sent offer must be shared using its original PDF", Response.Status.CONFLICT);
        }
        String attemptId = request.attemptId() == null || request.attemptId().isBlank()
                ? UUID.randomUUID().toString()
                : request.attemptId();
        return Response.ok(sendDocument(
                storedDocumentId, document, customerLink.toString(), request.documentId() != null
                        && !request.documentId().isBlank(),
                attemptId, request.resend())).build();
    }

    @POST
    @Path("/offers/{documentId}/pdf-access")
    public java.util.Map<String, UUID> grantStoredOfferPdfAccess(@PathParam("documentId") String documentId) {
        requireReference(documentId);
        if (!postgresDocuments.isResolvable()) {
            throw new ServiceUnavailableException("Offer PDF sharing is not configured");
        }
        PostgresDocumentRepository documents = postgresDocuments.get();
        documents.findByIdAndOwner(documentId, ownerId())
                .filter(document -> document.type() == DocumentType.OFFER)
                .orElseThrow(() -> new NotFoundException("Offer PDF was not found"));
        UUID accessKey = documents.findOfferPdfAccessKey(documentId).orElseGet(() -> {
            UUID newKey = UUID.randomUUID();
            documents.grantOfferPdfAccess(documentId, newKey);
            return newKey;
        });
        return java.util.Map.of("accessKey", accessKey);
    }

    @GET
    @Path("/offer-pdfs/{accessKey}")
    @PermitAll
    @Produces(APPLICATION_PDF)
    public Response getSharedOfferPdf(@PathParam("accessKey") UUID accessKey) {
        if (!postgresDocuments.isResolvable()) {
            throw new NotFoundException("Offer PDF was not found");
        }

        Document document = postgresDocuments.get().findSharedOfferPdf(accessKey)
                .orElseThrow(() -> new NotFoundException("Offer PDF was not found"));

        return pdfResponse(document, true);
    }

    @POST
    @Path("/invoices/{businessKey}/share")
    public DocumentSendAttempt shareInvoice(
            @PathParam("businessKey") String businessKey, SendRequest request) {
        requireReference(businessKey);
        String storedDocumentId = findByReference(DocumentType.INVOICE, businessKey).documentId();
        Document document = findDocument(storedDocumentId);
        String attemptId = request == null || request.attemptId() == null || request.attemptId().isBlank()
                ? UUID.randomUUID().toString()
                : request.attemptId();
        return sendDocument(
                storedDocumentId, document, null, false, attemptId, request != null && request.resend());
    }

    private DocumentSendAttempt sendDocument(
            String storedDocumentId,
            Document document,
            String accessLink,
            boolean grantOfferPdfAccess,
            String attemptId,
            boolean explicitResend) {
        UUID parsedAttemptId;
        try {
            parsedAttemptId = UUID.fromString(attemptId);
        } catch (IllegalArgumentException exception) {
            throw new BadRequestException("Invalid send attempt id");
        }

        if (document.recipientEmail() == null || document.recipientEmail().isBlank()) {
            throw new WebApplicationException("Document has no recipient email", Response.Status.CONFLICT);
        }
        if (document.type() == DocumentType.OFFER && (accessLink == null || accessLink.isBlank())) {
            throw new BadRequestException("Offer access link is required");
        }
        if (!documentSender.isResolvable()) {
            throw new ServiceUnavailableException("Document sending is not configured");
        }
        DocumentRepository documents = documentRepository();
        var existingAttempt = documents.findSendAttempt(storedDocumentId, parsedAttemptId.toString());
        if (existingAttempt.isPresent()) {
            return existingAttempt.get();
        }

        if (document.type() == DocumentType.OFFER) {
            validateOfferDispatch(document.referenceId(), explicitResend);
        }

        SendAttemptReservation reservation = documents.reserveSendAttempt(
                storedDocumentId, ownerId(), parsedAttemptId.toString(), explicitResend);
        if (!reservation.shouldSend()) {
            return reservation.attempt();
        }
        Document finalDocument = documents.findByIdAndOwner(storedDocumentId, ownerId())
                .orElseThrow(() -> new NotFoundException("Document was not found"));

        String customerAccessLink = accessLink;
        try {
            if (document.type() == DocumentType.OFFER && grantOfferPdfAccess) {
                UUID accessKey = UUID.randomUUID();
                documents.grantOfferPdfAccess(storedDocumentId, accessKey);
                customerAccessLink += "?pdf=" + accessKey;
            }
            documentSender.get().sendToCustomer(finalDocument, customerAccessLink);
        } catch (RuntimeException failure) {
            String message = failure.getMessage() == null || failure.getMessage().isBlank()
                    ? failure.getClass().getSimpleName()
                    : failure.getMessage();
            return documents.completeSendAttempt(
                    storedDocumentId, parsedAttemptId.toString(), false,
                    message.length() > 2000 ? message.substring(0, 2000) : message);
        }

        return documents.completeSendAttempt(storedDocumentId, parsedAttemptId.toString(), true, null);
    }

    private void ensureOfferDocumentCanBeGenerated(String businessKey) {
        if (!offerService.isResolvable()) {
            throw new ServiceUnavailableException("Offer status verification is not configured");
        }
        String authorization = jwt.getRawToken() == null ? null : "Bearer " + jwt.getRawToken();
        OfferResponse offer = offerService.get().getOffer(businessKey, authorization);
        boolean editable = offer != null
                && ("ENTWURF".equals(offer.status()) || "VERSANDBEREIT".equals(offer.status()));
        if (!editable || sentDocumentId(businessKey) != null) {
            throw new WebApplicationException(
                    "A sent offer cannot be changed or regenerated", Response.Status.CONFLICT);
        }
    }

    private String sentDocumentId(String businessKey) {
        return documentRepository().findSendAttemptsByReferenceAndOwner(
                        DocumentType.OFFER, businessKey, ownerId()).stream()
                .filter(attempt -> "SENT".equals(attempt.result()))
                .min(Comparator.comparing(DocumentSendAttempt::attemptedAt))
                .map(DocumentSendAttempt::documentId)
                .orElse(null);
    }

    private void validateOfferDispatch(String businessKey, boolean explicitResend) {
        if (!offerService.isResolvable()) {
            throw new ServiceUnavailableException("Offer status verification is not configured");
        }
        String authorization = jwt.getRawToken() == null ? null : "Bearer " + jwt.getRawToken();
        OfferResponse offer = offerService.get().getOffer(businessKey, authorization);
        String status = offer == null ? null : offer.status();
        boolean initialSend = "ENTWURF".equals(status) || "VERSANDBEREIT".equals(status);
        boolean previouslySent = "VERSENDET".equals(status)
                || "ANGENOMMEN".equals(status)
                || "ABGELEHNT".equals(status)
                || "AENDERUNG_GEWUENSCHT".equals(status);
        if (!initialSend && !(explicitResend && previouslySent)) {
            throw new WebApplicationException(
                    "This offer is no longer valid for sending", Response.Status.CONFLICT);
        }
    }

    private DocumentMetadata findByReference(DocumentType type, String referenceId) {
        requireReference(referenceId);
        return documentRepository().findLatestMetadataByReferenceAndOwner(type, referenceId, ownerId())
                .orElseThrow(() -> new NotFoundException("Document was not found"));
    }

    private Document findDocument(String documentId) {
        String ownerId = ownerId();
        return documentRepository().findByIdAndOwner(documentId, ownerId)
                .filter(document -> ownerId.equals(document.ownerId()))
                .orElseThrow(() -> new NotFoundException("Document was not found"));
    }

    private DocumentRepository documentRepository() {
        if (!repository.isResolvable()) {
            throw new ServiceUnavailableException("Document storage is not configured");
        }
        return repository.get();
    }

    private String ownerId() {
        // Technischer Aufruf der Process Engine (process-api, Realm-Rolle process-engine):
        // Eigentümer ist der Handwerker aus dem Header X-Handwerker-Id.
        if (identity.hasRole(TECHNICAL_ROLE)) {
            String handwerkerId = httpHeaders == null ? null : httpHeaders.getHeaderString(HANDWERKER_HEADER);
            if (handwerkerId == null || handwerkerId.isBlank()) {
                throw new BadRequestException("Header " + HANDWERKER_HEADER + " fehlt für den technischen Aufruf.");
            }
            return handwerkerId;
        }
        return identity.getPrincipal().getName();
    }

    private static void requireReference(String reference) {
        if (reference.isBlank()) {
            throw new BadRequestException("Document reference is required");
        }
    }

    private static Response created(String documentId) {
        return Response.status(Response.Status.CREATED).entity(new CreatedDocument(documentId)).build();
    }

    private static Response pdfResponse(Document document, boolean inline) {
        String fileName = document.fileName().replaceAll("[^A-Za-z0-9_.-]", "_");
        return Response.ok(document.pdfContent(), APPLICATION_PDF)
                .header("Content-Disposition",
                        (inline ? "inline" : "attachment") + "; filename=\"" + fileName + "\"")
                .header("Cache-Control", "private, no-store")
                .build();
    }

    public record CreatedDocument(String documentId) {
    }

    public record GenerateInvoiceRequest(JsonNode rechnungsentwurf) {
    }

    public record GenerateOfferRequest(
            DocumentSnapshot snapshot,
            String customerId,
            String recipientEmail) {
    }

    public record OfferPreviewRequest(DocumentSnapshot snapshot) {
    }

    public record OfferShareRequest(
            String accessLink, String documentId, String attemptId, boolean resend) {
        public OfferShareRequest(String accessLink) {
            this(accessLink, null, null, false);
        }

        public OfferShareRequest(String accessLink, String documentId) {
            this(accessLink, documentId, null, false);
        }
    }

    public record SendRequest(String attemptId, boolean resend) {
    }
}
