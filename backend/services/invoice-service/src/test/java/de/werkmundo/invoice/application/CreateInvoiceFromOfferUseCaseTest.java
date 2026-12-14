package de.werkmundo.invoice.application;

import de.werkmundo.invoice.document.infrastructure.PostgresDocumentTestProfile;
import de.werkmundo.invoice.domain.InvoiceRepository;
import de.werkmundo.invoice.domain.InvoiceStatus;
import de.werkmundo.invoice.infrastructure.offer.InvoiceOfferLoader;
import de.werkmundo.invoice.infrastructure.offer.OfferPositionResponse;
import de.werkmundo.invoice.infrastructure.offer.OfferResponse;
import de.werkmundo.invoice.infrastructure.offer.OfferServiceClient;
import de.werkmundo.invoice.domain.InvoiceCustomerSnapshot;
import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.WebApplicationException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@QuarkusTest
@TestProfile(PostgresDocumentTestProfile.class)
@EnabledIfEnvironmentVariable(named = "DOCUMENT_DB_TESTS", matches = "true")
class CreateInvoiceFromOfferUseCaseTest {

    private static final String AUTHORIZATION = "Bearer test-token";

    private final String owner = "invoice-flow-test-" + UUID.randomUUID();
    private final String businessKey = "offer-" + UUID.randomUUID();

    @Inject
    CreateInvoiceDraftUseCase createDraft;

    @Inject
    Instance<InvoiceRepository> repositories;

    @Inject
    AgroalDataSource dataSource;

    @AfterEach
    void removeOnlyThisTestsInvoices() throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "DELETE FROM invoices WHERE owner_id = ?")) {

            statement.setString(1, owner);
            statement.executeUpdate();
        }
    }

    @Test
    void storesDiscountFromAcceptedOfferAndReusesItOnRetry() {
        var source = offer(owner);
        var discount = new de.werkmundo.invoice.domain.Discount(new BigDecimal("12.50"),
                de.werkmundo.invoice.domain.InvoicePositionType.MATERIAL);
        var discounted = new OfferResponse(source.businessKey(), source.status(), source.customerId(),
                source.handwerkerId(), source.positions(), source.kundendaten(), discount);
        var created = useCase((key, auth) -> discounted).create(businessKey, owner, AUTHORIZATION);
        var loaded = repositories.get().findById(created.id(), owner).orElseThrow();
        assertEquals(discount, loaded.discount());
        assertEquals(new BigDecimal("21.87"), loaded.gesamtPreis());
        var retry = useCase((key, auth) -> { throw new AssertionError("Must reuse saved invoice"); })
                .create(businessKey, owner, AUTHORIZATION);
        assertEquals(loaded.id(), retry.id());
        assertEquals(discount, retry.discount());
    }

    @Test
    void createsInvoiceFromOwnAcceptedOfferAndCustomer() {
        OfferServiceClient offerClient = (key, authorization) -> {
            assertEquals(businessKey, key);
            assertEquals(AUTHORIZATION, authorization);
            return offer(owner);
        };

        var useCase = useCase(offerClient);

        var created = useCase.create(businessKey, owner, AUTHORIZATION);
        var loaded = repositories.get()
                .findById(created.id(), owner)
                .orElseThrow();

        assertEquals(businessKey, loaded.offerBusinessKey());
        assertEquals(InvoiceStatus.ENTWURF, loaded.status());
        assertEquals("Max", loaded.kundendaten().vorname());
        assertEquals("max@example.com", loaded.kundendaten().email());
        assertEquals(new BigDecimal("25.00"), loaded.gesamtPreis());
        assertEquals(1, loaded.positions().size());
        assertEquals(new BigDecimal("25.00"),
                loaded.positions().getFirst().positionsPreis());
        assertNull(loaded.rechnungsnummer());
    }

    @Test
    void copiesCustomerAndAgreedPositionsWithoutNumberOrPdf() throws Exception {
        OfferResponse sourceOffer = offer(owner);
        InvoiceCustomerSnapshot sourceCustomer = sourceOffer.kundendaten();
        long counterBefore;
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement();
             var result = statement.executeQuery(
                     "SELECT COALESCE(SUM(last_number), 0) FROM invoice_number_counter")) {
            result.next();
            counterBefore = result.getLong(1);
        }

        var created = useCase((key, auth) -> sourceOffer)
                .create(businessKey, owner, AUTHORIZATION);
        var loaded = repositories.get().findById(created.id(), owner).orElseThrow();

        assertEquals(businessKey, loaded.offerBusinessKey());
        assertEquals(InvoiceStatus.ENTWURF, loaded.status());
        assertEquals(sourceCustomer, loaded.kundendaten());
        var sourcePosition = sourceOffer.positions().getFirst();
        var position = loaded.positions().getFirst();
        assertEquals(sourcePosition.bezeichnung(), position.bezeichnung());
        assertEquals(0, sourcePosition.menge().compareTo(position.menge()));
        assertEquals(sourcePosition.einheit(), position.einheit());
        assertEquals(0, sourcePosition.einzelPreis().compareTo(position.einzelPreis()));
        assertNull(loaded.rechnungsnummer());

        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement();
             var result = statement.executeQuery(
                     "SELECT COALESCE(SUM(last_number), 0) FROM invoice_number_counter")) {
            result.next();
            assertEquals(counterBefore, result.getLong(1));
        }
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM documents WHERE owner_id = ?")) {
            statement.setString(1, owner);
            try (var result = statement.executeQuery()) {
                result.next();
                assertEquals(0, result.getInt(1));
            }
        }
    }

    @Test
    void changingStoredDraftDoesNotChangeSourceOfferOrCustomer() throws Exception {
        OfferResponse sourceOffer = offer(owner);
        InvoiceCustomerSnapshot sourceCustomer = sourceOffer.kundendaten();
        var created = useCase((key, auth) -> sourceOffer)
                .create(businessKey, owner, AUTHORIZATION);

        // Die Bearbeitungs-API gehört zu #137. Hier nur die unabhängige Speicherung prüfen.
        try (var connection = dataSource.getConnection();
             var customer = connection.prepareStatement(
                     "UPDATE invoices SET kunde_vorname = ? WHERE id = ?");
             var position = connection.prepareStatement(
                     "UPDATE invoice_positions SET bezeichnung = ? WHERE invoice_id = ?")) {
            customer.setString(1, "Geänderter Rechnungsempfänger");
            customer.setObject(2, created.id());
            assertEquals(1, customer.executeUpdate());
            position.setString(1, "Geänderte Rechnungsposition");
            position.setObject(2, created.id());
            assertEquals(1, position.executeUpdate());
        }

        var changed = repositories.get().findById(created.id(), owner).orElseThrow();
        assertEquals("Geänderter Rechnungsempfänger", changed.kundendaten().vorname());
        assertEquals("Geänderte Rechnungsposition", changed.positions().getFirst().bezeichnung());
        assertEquals("Max", sourceCustomer.vorname());
        assertEquals("Material", sourceOffer.positions().getFirst().bezeichnung());
        assertEquals(new BigDecimal("12.50"), sourceOffer.positions().getFirst().einzelPreis());
        assertEquals(businessKey, changed.offerBusinessKey());
    }

    @Test
    void rejectsForeignOfferBeforeLoadingCustomerOrSaving() {
        OfferServiceClient offerClient =
                (key, authorization) -> offer("other-owner");

        var useCase = useCase(offerClient);

        assertThrows(ForbiddenException.class,
                () -> useCase.create(businessKey, owner, AUTHORIZATION));

        assertTrue(repositories.get().findByOwner(owner).isEmpty());
    }

    @Test
    void rejectsMissingAcceptedCustomerSnapshotWithoutSaving() {
        var source = offer(owner);
        var useCase = useCase((key, authorization) -> new OfferResponse(
                source.businessKey(), source.status(), source.customerId(),
                source.handwerkerId(), source.positions(), null));
        var exception = assertThrows(WebApplicationException.class,
                () -> useCase.create(businessKey, owner, AUTHORIZATION));
        assertEquals(422, exception.getResponse().getStatus());
        assertTrue(repositories.get().findByOwner(owner).isEmpty());
    }

    @Test
    void repeatedRequestReturnsSavedInvoiceWithoutCallingRemoteServices() {
        UUID key = UUID.randomUUID();

        var initialUseCase = useCase((requestedKey, authorization) -> offer(owner));

        var first = initialUseCase.create(
                businessKey, owner, AUTHORIZATION, key);

        OfferServiceClient unavailableOfferClient = (requestedKey, authorization) -> {
            fail("Bei Wiederholung darf kein Angebotsabruf erfolgen");
            return null;
        };

        var repeatedUseCase = useCase(unavailableOfferClient);

        var repeated = repeatedUseCase.create(
                businessKey, owner, AUTHORIZATION, key);

        assertEquals(first.id(), repeated.id());
        assertEquals(first.positions(), repeated.positions());
        assertEquals(1, repositories.get().findByOwner(owner).size());
    }

    @Test
    void newRequestKeyReturnsExistingNumberedInvoiceWithoutRemoteCalls() throws Exception {
        var first = useCase((key, auth) -> offer(owner))
                .create(businessKey, owner, AUTHORIZATION, UUID.randomUUID());
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "UPDATE invoices SET rechnungsnummer = ?, status = NULL WHERE id = ?")) {
            statement.setString(1, "RE-203-" + UUID.randomUUID());
            statement.setObject(2, first.id());
            assertEquals(1, statement.executeUpdate());
        }
        var saved = repositories.get().findById(first.id(), owner).orElseThrow();
        var useCase = useCase((key, auth) -> {
            fail("Vorhandene Rechnung darf keinen Angebotsabruf auslösen");
            return null;
        });
        var repeated = useCase.create(businessKey, owner, AUTHORIZATION, UUID.randomUUID());
        assertEquals(saved, repeated);
        assertEquals(1, repositories.get().findByOwner(owner).size());
    }

    @Test
    void usesAcceptedVersionInsteadOfLaterDraftAndKeepsBothSourcesUnchanged() throws Exception {
        var accepted = offer(owner);
        var laterKey = businessKey + "-replacement";
        var laterCustomer = new InvoiceCustomerSnapshot(
                "Neue", "Kundendaten", "neu@example.com", "Neue Strasse", "99", "99999", "Neustadt");
        var laterDraft = new OfferResponse(
                laterKey, "ENTWURF", "42", owner,
                List.of(new OfferPositionResponse("Anderer Hersteller", "Andere Position",
                        BigDecimal.ONE, "m", "anderer-artikel", new BigDecimal("99.00"), 1, "MATERIAL")),
                laterCustomer);
        var versions = java.util.Map.of(businessKey, accepted, laterKey, laterDraft);
        var loadedKeys = new java.util.ArrayList<String>();
        var useCase = useCase((key, auth) -> {
            loadedKeys.add(key);
            return versions.get(key);
        });

        var created = useCase.create(businessKey, owner, AUTHORIZATION, UUID.randomUUID());
        var saved = repositories.get().findById(created.id(), owner).orElseThrow();
        assertEquals(List.of(businessKey), loadedKeys);
        assertEquals(businessKey, saved.offerBusinessKey());
        assertEquals(accepted.kundendaten(), saved.kundendaten());
        assertEquals("Material", saved.positions().getFirst().bezeichnung());
        assertEquals(new BigDecimal("12.50"), saved.positions().getFirst().einzelPreis());
        assertEquals(new BigDecimal("25.00"), saved.gesamtPreis());

        var rejected = assertThrows(WebApplicationException.class,
                () -> useCase.create(laterKey, owner, AUTHORIZATION, UUID.randomUUID()));
        assertEquals(409, rejected.getResponse().getStatus());
        assertEquals(1, repositories.get().findByOwner(owner).size());

        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "UPDATE invoice_positions SET einzel_preis = 1, bezeichnung = 'Rechnung geändert' WHERE invoice_id = ?")) {
            statement.setObject(1, created.id());
            assertEquals(1, statement.executeUpdate());
        }
        assertEquals("Rechnung geändert", repositories.get().findById(created.id(), owner)
                .orElseThrow().positions().getFirst().bezeichnung());
        assertEquals(accepted, versions.get(businessKey));
        assertEquals("Material", versions.get(businessKey).positions().getFirst().bezeichnung());
        assertEquals(new BigDecimal("12.50"), versions.get(businessKey).positions().getFirst().einzelPreis());
        assertEquals(laterDraft, versions.get(laterKey));
        assertEquals(laterCustomer, versions.get(laterKey).kundendaten());
    }

    private CreateInvoiceFromOfferUseCase useCase(OfferServiceClient offerClient) {
        return new CreateInvoiceFromOfferUseCase(
                new InvoiceOfferLoader(offerClient), createDraft, repositories);
    }

    private OfferResponse offer(String offerOwner) {
        return new OfferResponse(
                businessKey,
                "ANGENOMMEN",
                "42",
                offerOwner,
                List.of(new OfferPositionResponse(
                        "Testhersteller",
                        "Material",
                        new BigDecimal("2"),
                        "Stk.",
                        "catalog-test",
                        new BigDecimal("12.50"),
                        1,
                        "MATERIAL"
                )),
                customer()
        );
    }

    private InvoiceCustomerSnapshot customer() {
        return new InvoiceCustomerSnapshot(
                "Max", "Mustermann", "max@example.com",
                "Musterstrasse", "12", "85049", "Ingolstadt", "KD-202612-0001");
    }
}
