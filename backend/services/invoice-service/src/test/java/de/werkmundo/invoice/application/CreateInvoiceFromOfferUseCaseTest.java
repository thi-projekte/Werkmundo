package de.werkmundo.invoice.application;

import de.werkmundo.invoice.document.infrastructure.PostgresDocumentTestProfile;
import de.werkmundo.invoice.domain.InvoiceRepository;
import de.werkmundo.invoice.domain.InvoiceStatus;
import de.werkmundo.invoice.infrastructure.offer.InvoiceOfferLoader;
import de.werkmundo.invoice.infrastructure.offer.OfferPositionResponse;
import de.werkmundo.invoice.infrastructure.offer.OfferResponse;
import de.werkmundo.invoice.infrastructure.offer.OfferServiceClient;
import de.werkmundo.invoice.infrastructure.user.CustomerResponse;
import de.werkmundo.invoice.infrastructure.user.UserServiceClient;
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
    void createsInvoiceFromOwnAcceptedOfferAndCustomer() {
        OfferServiceClient offerClient = (key, authorization) -> {
            assertEquals(businessKey, key);
            assertEquals(AUTHORIZATION, authorization);
            return offer(owner);
        };

        UserServiceClient userClient = (id, authorization) -> {
            assertEquals(Long.valueOf(42), id);
            assertEquals(AUTHORIZATION, authorization);
            return customer(42L);
        };

        var useCase = useCase(offerClient, userClient);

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
        CustomerResponse sourceCustomer = customer(42L);
        long counterBefore;
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement();
             var result = statement.executeQuery(
                     "SELECT COALESCE(SUM(last_number), 0) FROM invoice_number_counter")) {
            result.next();
            counterBefore = result.getLong(1);
        }

        var created = useCase((key, auth) -> sourceOffer, (id, auth) -> sourceCustomer)
                .create(businessKey, owner, AUTHORIZATION);
        var loaded = repositories.get().findById(created.id(), owner).orElseThrow();

        assertEquals(businessKey, loaded.offerBusinessKey());
        assertEquals(InvoiceStatus.ENTWURF, loaded.status());
        assertEquals(new de.werkmundo.invoice.domain.InvoiceCustomerSnapshot(
                sourceCustomer.firstName(), sourceCustomer.lastName(), sourceCustomer.email(),
                sourceCustomer.street(), sourceCustomer.houseNumber(),
                sourceCustomer.zipCode(), sourceCustomer.city()), loaded.kundendaten());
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
        CustomerResponse sourceCustomer = customer(42L);
        var created = useCase((key, auth) -> sourceOffer, (id, auth) -> sourceCustomer)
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
        assertEquals("Max", sourceCustomer.firstName());
        assertEquals("Material", sourceOffer.positions().getFirst().bezeichnung());
        assertEquals(new BigDecimal("12.50"), sourceOffer.positions().getFirst().einzelPreis());
        assertEquals(businessKey, changed.offerBusinessKey());
    }

    @Test
    void rejectsForeignOfferBeforeLoadingCustomerOrSaving() {
        OfferServiceClient offerClient =
                (key, authorization) -> offer("other-owner");

        UserServiceClient userClient = (id, authorization) -> {
            fail("Bei fremdem Angebot darf kein Kundenabruf erfolgen");
            return null;
        };

        var useCase = useCase(offerClient, userClient);

        assertThrows(ForbiddenException.class,
                () -> useCase.create(businessKey, owner, AUTHORIZATION));

        assertTrue(repositories.get().findByOwner(owner).isEmpty());
    }

    @Test
    void rejectsMismatchedCustomerWithoutSaving() {
        OfferServiceClient offerClient =
                (key, authorization) -> offer(owner);

        UserServiceClient userClient =
                (id, authorization) -> customer(99L);

        var useCase = useCase(offerClient, userClient);

        WebApplicationException exception = assertThrows(
                WebApplicationException.class,
                () -> useCase.create(businessKey, owner, AUTHORIZATION));

        assertEquals(502, exception.getResponse().getStatus());
        assertTrue(repositories.get().findByOwner(owner).isEmpty());
    }

    @Test
    void repeatedRequestReturnsSavedInvoiceWithoutCallingRemoteServices() {
        UUID key = UUID.randomUUID();

        var initialUseCase = useCase(
                (requestedKey, authorization) -> offer(owner),
                (customerId, authorization) -> customer(42L)
        );

        var first = initialUseCase.create(
                businessKey, owner, AUTHORIZATION, key);

        OfferServiceClient unavailableOfferClient = (requestedKey, authorization) -> {
            fail("Bei Wiederholung darf kein Angebotsabruf erfolgen");
            return null;
        };

        UserServiceClient unavailableUserClient = (customerId, authorization) -> {
            fail("Bei Wiederholung darf kein Kundenabruf erfolgen");
            return null;
        };

        var repeatedUseCase = useCase(
                unavailableOfferClient, unavailableUserClient);

        var repeated = repeatedUseCase.create(
                businessKey, owner, AUTHORIZATION, key);

        assertEquals(first.id(), repeated.id());
        assertEquals(first.positions(), repeated.positions());
        assertEquals(1, repositories.get().findByOwner(owner).size());
    }

    @Test
    void newRequestKeyReturnsExistingNumberedInvoiceWithoutRemoteCalls() throws Exception {
        var first = useCase((key, auth) -> offer(owner), (id, auth) -> customer(42L))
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
        }, (id, auth) -> {
            fail("Vorhandene Rechnung darf keinen Kundenabruf auslösen");
            return null;
        });
        var repeated = useCase.create(businessKey, owner, AUTHORIZATION, UUID.randomUUID());
        assertEquals(saved, repeated);
        assertEquals(1, repositories.get().findByOwner(owner).size());
    }

    private CreateInvoiceFromOfferUseCase useCase(
        OfferServiceClient offerClient,
        UserServiceClient userClient) {

    return new CreateInvoiceFromOfferUseCase(
            new InvoiceOfferLoader(offerClient),
            userClient,
            createDraft,
            repositories
        );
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
                ))
        );
    }

    private CustomerResponse customer(Long id) {
        return new CustomerResponse(
                id,
                "max@example.com",
                "Max",
                "Mustermann",
                "Musterstrasse",
                "12",
                "85049",
                "Ingolstadt"
        );
    }
}
