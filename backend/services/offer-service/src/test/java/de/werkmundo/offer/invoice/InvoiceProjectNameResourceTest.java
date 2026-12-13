package de.werkmundo.offer.invoice;

import de.werkmundo.offer.api.H2StartupTestProfile;
import de.werkmundo.offer.invoice.dto.CreateInvoiceRequest;
import de.werkmundo.offer.offer.Offer;
import de.werkmundo.offer.offer.OfferSnapshot;
import de.werkmundo.offer.user.CustomerDTO;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

@QuarkusTest
@TestProfile(H2StartupTestProfile.class)
@TestSecurity(user = "invoice-project-owner", roles = "OWNER")
@OidcSecurity(claims = {
        @Claim(key = "sub", value = "invoice-project-owner")
})
class InvoiceProjectNameResourceTest {

    @Inject
    InvoiceService invoiceService;

    private final String businessKey = "invoice-project-" + UUID.randomUUID();
    private Long invoiceId;

    @AfterEach
    void removeTestData() {
        QuarkusTransaction.requiringNew().run(() -> {
            Invoice invoice = Invoice.find("offerBusinessKey", businessKey).firstResult();
            if (invoice != null) invoice.delete();
            Offer offer = Offer.find("businessKey", businessKey).firstResult();
            if (offer != null) offer.delete();
        });
    }

    @Test
    void savesProjectNameOnInvoiceDraft() {
        createInvoice(null);

        given()
                .contentType("application/json")
                .body(Map.of("projectName", "Neues Projekt"))
                .when()
                .put("/rechnungen/" + invoiceId + "/project-name")
                .then()
                .statusCode(200)
                .body("projectName", org.hamcrest.Matchers.equalTo("Neues Projekt"));

        QuarkusTransaction.requiringNew().run(() -> {
            Invoice invoice = Invoice.findById(invoiceId);
            assertEquals("Neues Projekt", invoice.projectName);
        });
    }

    @Test
    void rejectsProjectNameChangesAfterInvoiceNumbering() {
        createInvoice("RE-TEST-" + UUID.randomUUID());

        given()
                .contentType("application/json")
                .body(Map.of("projectName", "Nicht ändern"))
                .when()
                .put("/rechnungen/" + invoiceId + "/project-name")
                .then()
                .statusCode(409);
    }

    @Test
    void copiesOfferProjectNameWhenCreatingInvoiceDraft() {
        QuarkusTransaction.requiringNew().run(() -> {
            Offer offer = new Offer();
            offer.businessKey = businessKey;
            offer.handwerkerId = "invoice-project-owner";
            offer.customerId = "1";
            offer.status = Offer.STATUS_ANGENOMMEN;
            offer.title = "Angebotsbetreff";
            CustomerDTO customer = new CustomerDTO();
            customer.firstName = "Ada";
            customer.lastName = "Lovelace";
            customer.email = "ada@example.com";
            offer.snapshot = OfferSnapshot.from(offer, customer);
            offer.persist();
        });

        CreateInvoiceRequest request = new CreateInvoiceRequest();
        request.businessKey = businessKey;
        var response = QuarkusTransaction.requiringNew().call(() -> invoiceService.createInvoice(request));
        invoiceId = response.id;

        assertEquals("Angebotsbetreff", response.projectName);
        QuarkusTransaction.requiringNew().run(() -> {
            Invoice invoice = Invoice.findById(invoiceId);
            assertEquals("Angebotsbetreff", invoice.projectName);
        });
    }

    private void createInvoice(String invoiceNumber) {
        QuarkusTransaction.requiringNew().run(() -> {
            Offer offer = new Offer();
            offer.businessKey = businessKey;
            offer.handwerkerId = "invoice-project-owner";
            offer.status = Offer.STATUS_ANGENOMMEN;
            offer.persist();

            Invoice invoice = new Invoice();
            invoice.offerBusinessKey = businessKey;
            invoice.rechnungsnummer = invoiceNumber;
            invoice.projectName = "Ursprünglicher Betreff";
            invoice.persist();
            invoiceId = invoice.id;
        });
    }
}
