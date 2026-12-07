package de.werkmundo.invoice.document.api;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.startsWith;

import de.werkmundo.invoice.document.application.port.DocumentSender;
import de.werkmundo.invoice.document.application.port.DocumentPdfGenerator;
import de.werkmundo.invoice.document.application.port.InvoicePdfGenerator;
import de.werkmundo.invoice.document.domain.DocumentRepository;
import de.werkmundo.invoice.document.domain.Document;
import de.werkmundo.invoice.document.domain.DocumentSnapshot;
import de.werkmundo.invoice.document.domain.DocumentSendAttempt;
import de.werkmundo.invoice.document.domain.DocumentType;
import de.werkmundo.invoice.document.domain.DocumentMetadata;
import de.werkmundo.invoice.document.domain.SendAttemptReservation;
import de.werkmundo.invoice.infrastructure.offer.OfferResponse;
import de.werkmundo.invoice.infrastructure.offer.OfferServiceClient;
import jakarta.annotation.Priority;
import jakarta.enterprise.inject.Alternative;
import io.quarkus.arc.lookup.LookupIfProperty;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

@QuarkusTest
class DocumentResourceTest {
    private static final byte[] TEST_PDF = {1, 2, 3};
    private static final String METADATA_ROUTE = "/documents/{documentId}";

    @Inject
    Instance<DocumentRepository> repository;

    @Inject
    TestAdapters adapters;

    @Test
    void requiresAuthentication() {
        given()
                .when().get(METADATA_ROUTE, "unknown")
                .then().statusCode(401);
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void returnsNotFoundForUnknownDocument() {
        given()
                .when().get(METADATA_ROUTE, "unknown")
                .then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "handwerker-99")
    void returnsNotFoundForAnotherOwnersDocument() {
        String documentId = repository.get().save(
                new Document(DocumentType.OFFER, "business-123", "handwerker-42", "kunde-1", null,
                        "angebot-business-123.pdf", TEST_PDF));

        given()
                .when().get(METADATA_ROUTE, documentId)
                .then().statusCode(404);
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void readsAndSharesStoredOfferDocument() {
        String documentId = repository.get().save(new Document(DocumentType.OFFER, "stored-offer",
                "handwerker-42", "kunde-1", "kunde@example.com", "angebot-stored-offer.pdf", TEST_PDF));
        String accessLink = "http://localhost:5173/angebote/annahme/token-123";

        given().when().get("/documents/offers/stored-offer")
                .then().statusCode(200)
                .body("documentId", equalTo(documentId))
                .body("referenceId", equalTo("stored-offer"))
                .body("type", equalTo("OFFER"))
                .body("fileName", equalTo("angebot-stored-offer.pdf"));
        given().when().get(METADATA_ROUTE + "/pdf", documentId)
                .then().statusCode(200).contentType("application/pdf");
        given().contentType("application/json")
                .body(Map.of("accessLink", accessLink))
                .when().post("/documents/offers/stored-offer/share").then().statusCode(200);
        assertEquals("kunde-1", adapters.lastSent().customerId());
        assertEquals(accessLink, adapters.lastAccessLink());
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void repeatedSendRequestDoesNotCreateAnotherEmailAndExplicitRetryIsLogged() {
        String documentId = repository.get().save(new Document(DocumentType.OFFER, "idempotent-offer",
                "handwerker-42", "kunde-1", "kunde@example.com", "angebot-idempotent-offer.pdf", TEST_PDF));
        String accessLink = "http://localhost:5173/angebote/annahme/token-123";
        String firstAttemptId = UUID.randomUUID().toString();
        int initialSendCount = adapters.sendCount();

        given().contentType("application/json")
                .body(Map.of("accessLink", accessLink, "documentId", documentId, "attemptId", firstAttemptId))
                .when().post("/documents/offers/idempotent-offer/share")
                .then().statusCode(200).body("result", equalTo("SENT"));
        given().contentType("application/json")
                .body(Map.of("accessLink", accessLink, "documentId", documentId, "attemptId", firstAttemptId))
                .when().post("/documents/offers/idempotent-offer/share")
                .then().statusCode(200).body("result", equalTo("SENT"));
        assertEquals(initialSendCount + 1, adapters.sendCount());

        given().contentType("application/json")
                .body(Map.of("accessLink", accessLink, "documentId", documentId,
                        "attemptId", UUID.randomUUID().toString(), "resend", true))
                .when().post("/documents/offers/idempotent-offer/share")
                .then().statusCode(200).body("result", equalTo("SENT"));
        assertEquals(initialSendCount + 2, adapters.sendCount());
        given().when().get("/documents/offers/idempotent-offer/send-attempts")
                .then().statusCode(200)
                .body("size()", equalTo(2))
                .body("[0].recipientEmail", equalTo("kunde@example.com"));
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void logsFailedAttemptAndAllowsAnExplicitRetry() {
        String documentId = repository.get().save(new Document(DocumentType.INVOICE, "failed-invoice",
                "handwerker-42", null, "kunde@example.com", "rechnung-failed-invoice.pdf", TEST_PDF));
        int initialSendCount = adapters.sendCount();
        adapters.failNextSend("Mailpit is unavailable");

        given().contentType("application/json")
                .body(Map.of("attemptId", UUID.randomUUID().toString(), "resend", false))
                .when().post("/documents/invoices/failed-invoice/share")
                .then().statusCode(200)
                .body("result", equalTo("FAILED"))
                .body("errorMessage", equalTo("Mailpit is unavailable"))
                .body("documentId", equalTo(documentId));

        given().contentType("application/json")
                .body(Map.of("attemptId", UUID.randomUUID().toString(), "resend", true))
                .when().post("/documents/invoices/failed-invoice/share")
                .then().statusCode(200).body("result", equalTo("SENT"));
        assertEquals(initialSendCount + 1, adapters.sendCount());
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void refusesToResendAReplacedOffer() {
        repository.get().save(new Document(DocumentType.OFFER, "replaced-offer",
                "handwerker-42", "kunde-1", "kunde@example.com", "angebot-replaced-offer.pdf", TEST_PDF));
        int initialSendCount = adapters.sendCount();
        adapters.setOfferStatus("STORNIERT");

        try {
            given().contentType("application/json")
                    .body(Map.of(
                            "accessLink", "http://localhost:5173/angebote/annahme/token-123",
                            "attemptId", UUID.randomUUID().toString(),
                            "resend", true))
                    .when().post("/documents/offers/replaced-offer/share")
                    .then().statusCode(409);
            assertEquals(initialSendCount, adapters.sendCount());
        } finally {
            adapters.setOfferStatus("ENTWURF");
        }
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void repeatedFinalDocumentGenerationReturnsTheSameDocument() {
        String body = """
                {
                  "snapshot": {
                    "documentDate": "2026-11-23",
                    "referenceNumber": "A-123",
                    "issuer": {"name": "Werkmundo"},
                    "customer": {"name": "Kunde"},
                    "items": [],
                    "netAmount": 0,
                    "taxLines": [],
                    "totalAmount": 0,
                    "currency": "EUR"
                  },
                  "customerId": "kunde-1",
                  "recipientEmail": "kunde@example.com"
                }
                """;
        String firstId = given().contentType("application/json").body(body)
                .when().post("/documents/offers/idempotent-document/generate")
                .then().statusCode(201).extract().path("documentId");
        String secondId = given().contentType("application/json").body(body)
                .when().post("/documents/offers/idempotent-document/generate")
                .then().statusCode(201).extract().path("documentId");

        assertEquals(firstId, secondId);
        assertEquals(1, repository.get().findMetadataByOwner("handwerker-42").stream()
                .filter(metadata -> "idempotent-document".equals(metadata.referenceId())).count());

        adapters.setOfferStatus("VERSENDET");
        try {
            given().contentType("application/json").body(body)
                    .when().post("/documents/offers/idempotent-document/generate")
                    .then().statusCode(409);
        } finally {
            adapters.setOfferStatus("ENTWURF");
        }
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void cannotResendSentOfferUsingAnotherPdf() {
        String originalDocumentId = repository.get().save(new Document(
                DocumentType.OFFER, "immutable-offer", "handwerker-42", "kunde-1",
                "kunde@example.com", "angebot-immutable-offer.pdf", TEST_PDF));
        String replacementDocumentId = repository.get().save(new Document(
                DocumentType.OFFER, "immutable-offer", "handwerker-42", "kunde-1",
                "kunde@example.com", "angebot-immutable-offer.pdf", new byte[] {4, 5, 6}));
        String accessLink = "http://localhost:5173/angebote/annahme/token-123";

        given().contentType("application/json")
                .body(Map.of("accessLink", accessLink, "documentId", originalDocumentId,
                        "attemptId", UUID.randomUUID().toString()))
                .when().post("/documents/offers/immutable-offer/share")
                .then().statusCode(200).body("result", equalTo("SENT"));

        given().contentType("application/json")
                .body(Map.of("accessLink", accessLink, "documentId", replacementDocumentId,
                        "attemptId", UUID.randomUUID().toString(), "resend", true))
                .when().post("/documents/offers/immutable-offer/share")
                .then().statusCode(409);
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void requiresAccessLinkWhenSharingOffer() {
        repository.get().save(new Document(DocumentType.OFFER, "offer-without-link",
                "handwerker-42", "kunde-1", null, "angebot-offer-without-link.pdf", TEST_PDF));

        given().contentType("application/json")
                .body("{}")
                .when().post("/documents/offers/offer-without-link/share")
                .then().statusCode(400);
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void createsAndDownloadsOfferDocument() {
        String id = given().contentType("application/json")
                .body("""
                        {
                          "snapshot": {
                            "documentDate": "2026-11-23",
                            "issuer": {"name": "Werkmundo"},
                            "customer": {"name": "Kunde"},
                            "items": [{
                              "description": "Material",
                              "quantity": 1,
                              "unit": "Stk.",
                              "unitPrice": 10,
                              "lineTotal": 10
                            }],
                            "netAmount": 10,
                            "taxLines": [],
                            "totalAmount": 11.9,
                            "currency": "EUR"
                          },
                          "customerId": "kunde-1",
                          "recipientEmail": "kunde@example.com"
                        }
                        """)
                .when().post("/documents/offers/offer-123/generate")
                .then().statusCode(201).extract().path("documentId");

        given().when().get(METADATA_ROUTE, id).then().statusCode(200)
                .body("type", equalTo("OFFER"))
                .body("referenceId", equalTo("offer-123"));
        byte[] pdf = given().when().get(METADATA_ROUTE + "/pdf", id)
                .then().statusCode(200).contentType("application/pdf").extract().asByteArray();
        assertArrayEquals(TEST_PDF, pdf);
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void previewsOfferWithoutSavingIt() {
        int documentCount = repository.get().findMetadataByOwner("handwerker-42").size();
        byte[] pdf = given().contentType("application/json")
                .body("""
                        {
                          "snapshot": {
                            "documentDate": "2026-11-23",
                            "issuer": {"name": "Werkmundo"},
                            "customer": {"name": "Kunde"},
                            "items": [],
                            "netAmount": 0,
                            "taxLines": [],
                            "totalAmount": 0,
                            "currency": "EUR",
                            "notes": "ENTWURF: Keine Angebotspositionen vorhanden."
                          }
                        }
                        """)
                .when().post("/documents/offers/offer-empty/preview")
                .then().statusCode(200).contentType("application/pdf")
                .header("Content-Disposition", startsWith("inline; filename="))
                .extract().asByteArray();

        assertArrayEquals(TEST_PDF, pdf);
        assertEquals(documentCount, repository.get().findMetadataByOwner("handwerker-42").size());
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void createsOfferDocumentWithoutPositions() {
        String id = given().contentType("application/json")
                .body("""
                        {
                          "snapshot": {
                            "documentDate": "2026-11-23",
                            "issuer": {"name": "Werkmundo"},
                            "customer": {"name": "Kunde"},
                            "items": [],
                            "netAmount": 0,
                            "taxLines": [],
                            "totalAmount": 0,
                            "currency": "EUR"
                          },
                          "customerId": "kunde-1",
                          "recipientEmail": "kunde@example.com"
                        }
                        """)
                .when().post("/documents/offers/offer-empty/generate")
                .then().statusCode(201).extract().path("documentId");

        given().when().get(METADATA_ROUTE, id).then().statusCode(200)
                .body("type", equalTo("OFFER"))
                .body("referenceId", equalTo("offer-empty"));
        byte[] pdf = given().when().get(METADATA_ROUTE + "/pdf", id)
                .then().statusCode(200).contentType("application/pdf")
                .extract().asByteArray();
        assertArrayEquals(TEST_PDF, pdf);
    }

    @Test
    @TestSecurity(user = "handwerker-99")
    void hidesForeignDocumentsFromDownloadListingAndSharing() {
        String id = repository.get().save(new Document(DocumentType.OFFER, "foreign-offer", "handwerker-42",
                "kunde-1", null, "angebot-foreign-offer.pdf", TEST_PDF));
        given().when().get(METADATA_ROUTE + "/pdf", id).then().statusCode(404);
        given().contentType("application/json")
                .body(Map.of("accessLink", "http://localhost:5173/angebote/annahme/token"))
                .when().post("/documents/offers/foreign-offer/share").then().statusCode(404);
        given().when().get("/documents").then().statusCode(200).body("size()", equalTo(0));
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void createsInvoiceFromArchivePayloadAndSharesIt() {
        String id = given().contentType("application/json")
                .body("""
                        {"rechnungsentwurf":{"kundendaten":{"email":"kunde@example.com"}}}
                        """)
                .when().post("/documents/invoices/rechnung-123/generate")
                .then().statusCode(201).extract().path("documentId");
        given().when().get(METADATA_ROUTE, id).then().statusCode(200)
                .body("type", equalTo("INVOICE"))
                .body("referenceId", equalTo("rechnung-123"));
        byte[] pdf = given().when().get(METADATA_ROUTE + "/pdf", id)
                .then().statusCode(200).contentType("application/pdf")
                .header("Content-Disposition", startsWith("attachment; filename="))
                .extract().asByteArray();
        assertArrayEquals(TEST_PDF, pdf);
        given().when().get(METADATA_ROUTE + "/pdf?inline=true", id)
                .then().statusCode(200).contentType("application/pdf")
                .header("Content-Disposition", startsWith("inline; filename="));
        given().contentType("application/json")
                .body(Map.of("attemptId", UUID.randomUUID().toString(), "resend", false))
                .when().post("/documents/invoices/rechnung-123/share")
                .then().statusCode(200).body("result", equalTo("SENT"));
        assertEquals("kunde@example.com", adapters.lastSent().recipientEmail());
    }

    @Test
    @TestSecurity(user = "handwerker-42")
    void rejectsInvoiceWithoutCustomerSnapshot() {
        given().contentType("application/json").body("{\"rechnungsentwurf\":{}}")
                .when().post("/documents/invoices/rechnung-123/generate")
                .then().statusCode(400);
    }

    @ApplicationScoped
    static class TestAdapters {
        private final AtomicReference<Document> lastSent = new AtomicReference<>();
        private final AtomicReference<String> lastAccessLink = new AtomicReference<>();
        private final AtomicReference<String> offerStatus = new AtomicReference<>("ENTWURF");
        private final java.util.concurrent.atomic.AtomicInteger sendCount =
                new java.util.concurrent.atomic.AtomicInteger();
        private final AtomicReference<String> sendFailure = new AtomicReference<>();
        private final Map<String, DocumentSendAttempt> sendAttempts = new LinkedHashMap<>();
        private final Map<UUID, String> sharedOfferPdfs = new LinkedHashMap<>();

        Document lastSent() {
            return lastSent.get();
        }

        String lastAccessLink() {
            return lastAccessLink.get();
        }

        int sendCount() {
            return sendCount.get();
        }

        void failNextSend(String message) {
            sendFailure.set(message);
        }

        void setOfferStatus(String status) {
            offerStatus.set(status);
        }

        @Produces
        @Alternative
        @Priority(1)
        InvoicePdfGenerator invoicePdfGenerator() {
            return draft -> TEST_PDF;
        }

        @Produces
        @Alternative
        @Priority(1)
        DocumentPdfGenerator documentPdfGenerator() {
            return (type, snapshot) -> TEST_PDF;
        }

        @Produces
        DocumentSender documentSender() {
            return (document, accessLink) -> {
                String failure = sendFailure.getAndSet(null);
                if (failure != null) {
                    throw new IllegalStateException(failure);
                }
                lastSent.set(document);
                lastAccessLink.set(accessLink);
                sendCount.incrementAndGet();
            };
        }

        @Produces
        @Alternative
        @Priority(1)
        @RestClient
        OfferServiceClient offerServiceClient() {
            return (businessKey, authorization) ->
                    new OfferResponse(businessKey, offerStatus.get(), "kunde-1", "handwerker-42", List.of());
        }

        @Produces
        @ApplicationScoped
        @LookupIfProperty(name = "document.storage.postgres.enabled", stringValue = "false", lookupIfMissing = true)
        DocumentRepository repository() {
            return new DocumentRepository() {
                private final Map<String, Document> documents = new LinkedHashMap<>();

                @Override
                public synchronized String save(Document document) {
                    String id = UUID.randomUUID().toString();
                    documents.put(id, document);
                    return id;
                }

                @Override
                public synchronized String saveFinal(Document document) {
                    var existing = documents.entrySet().stream()
                            .filter(entry -> {
                                Document current = entry.getValue();
                                return document.ownerId().equals(current.ownerId())
                                        && document.type() == current.type()
                                        && document.referenceId().equals(current.referenceId());
                            })
                            .reduce((older, newer) -> newer)
                            .orElse(null);
                    if (existing == null) {
                        return save(document);
                    }
                    boolean hasSendAttempts = sendAttempts.values().stream()
                            .anyMatch(attempt -> existing.getKey().equals(attempt.documentId()));
                    if (!hasSendAttempts) {
                        documents.put(existing.getKey(), document);
                    }
                    return existing.getKey();
                }

                @Override
                public synchronized Optional<Document> findByIdAndOwner(String documentId, String ownerId) {
                    return Optional.ofNullable(documents.get(documentId))
                            .filter(document -> ownerId.equals(document.ownerId()));
                }

                @Override
                public Optional<DocumentMetadata> findMetadataByIdAndOwner(String documentId, String ownerId) {
                    return findByIdAndOwner(documentId, ownerId)
                            .map(document -> DocumentMetadata.from(documentId, document));
                }

                @Override
                public synchronized List<DocumentMetadata> findMetadataByOwner(String ownerId) {
                    return documents.entrySet().stream()
                            .filter(entry -> ownerId.equals(entry.getValue().ownerId()))
                            .map(entry -> DocumentMetadata.from(entry.getKey(), entry.getValue()))
                            .toList();
                }

                @Override
                public synchronized Optional<DocumentMetadata> findLatestMetadataByReferenceAndOwner(
                        DocumentType type, String referenceId, String ownerId) {
                    return documents.entrySet().stream()
                            .filter(entry -> {
                                Document document = entry.getValue();
                                return ownerId.equals(document.ownerId()) && type == document.type()
                                        && referenceId.equals(document.referenceId());
                            })
                            .reduce((older, newer) -> newer)
                            .map(entry -> DocumentMetadata.from(entry.getKey(), entry.getValue()));
                }

                @Override
                public synchronized Optional<DocumentSendAttempt> findSendAttempt(
                        String documentId, String attemptId) {
                    return Optional.ofNullable(sendAttempts.get(attemptId))
                            .filter(attempt -> documentId.equals(attempt.documentId()));
                }

                @Override
                public synchronized SendAttemptReservation reserveSendAttempt(
                        String documentId, String ownerId, String attemptId, boolean explicitResend) {
                    DocumentSendAttempt existing = sendAttempts.get(attemptId);
                    if (existing != null) {
                        return new SendAttemptReservation(existing, false);
                    }
                    DocumentSendAttempt latest = sendAttempts.values().stream()
                            .filter(attempt -> documentId.equals(attempt.documentId()))
                            .reduce((older, newer) -> newer)
                            .orElse(null);
                    if (latest != null
                            && ("IN_PROGRESS".equals(latest.result()) || !explicitResend)) {
                        return new SendAttemptReservation(latest, false);
                    }
                    Document document = documents.get(documentId);
                    DocumentSendAttempt attempt = new DocumentSendAttempt(
                            attemptId, documentId, document.type(), document.referenceId(), document.recipientEmail(),
                            Instant.now(), null, "IN_PROGRESS", null);
                    sendAttempts.put(attemptId, attempt);
                    return new SendAttemptReservation(attempt, true);
                }

                @Override
                public synchronized DocumentSendAttempt completeSendAttempt(
                        String documentId, String attemptId, boolean sent, String errorMessage) {
                    DocumentSendAttempt current = sendAttempts.get(attemptId);
                    DocumentSendAttempt completed = new DocumentSendAttempt(
                            attemptId, documentId, current.documentType(), current.referenceId(),
                            current.recipientEmail(), current.attemptedAt(),
                            Instant.now(), sent ? "SENT" : "FAILED", errorMessage);
                    sendAttempts.put(attemptId, completed);
                    return completed;
                }

                @Override
                public synchronized void grantOfferPdfAccess(String documentId, UUID accessKey) {
                    sharedOfferPdfs.put(accessKey, documentId);
                }

                @Override
                public synchronized List<DocumentSendAttempt> findSendAttemptsByReferenceAndOwner(
                        DocumentType type, String referenceId, String ownerId) {
                    return sendAttempts.values().stream()
                            .filter(attempt -> {
                                Document document = documents.get(attempt.documentId());
                                return document != null && document.type() == type
                                        && referenceId.equals(document.referenceId())
                                        && ownerId.equals(document.ownerId());
                            })
                            .sorted((left, right) -> right.attemptedAt().compareTo(left.attemptedAt()))
                            .toList();
                }
            };
        }
    }
}
