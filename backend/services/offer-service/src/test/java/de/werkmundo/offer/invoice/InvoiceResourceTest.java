package de.werkmundo.offer.invoice;

import de.werkmundo.offer.offer.Offer;
import de.werkmundo.offer.offer.OfferPosition;
import de.werkmundo.offer.common.OfferPositionType;
import de.werkmundo.offer.processengine.ProcessEngineClient;
import de.werkmundo.offer.user.CustomerDTO;
import de.werkmundo.offer.user.UserServiceClient;
import io.quarkus.narayana.jta.QuarkusTransaction;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;

/**
 * Integrationstests für {@link InvoiceResource}: INV-2 (POST /rechnungen) und INV-3 (GET /rechnungen).
 */
@QuarkusTest
@io.quarkus.test.junit.TestProfile(de.werkmundo.offer.infrastructure.persistence.OfferPostgresTestProfile.class)
@TestSecurity(user = "test-user", roles = {"OWNER"})
@OidcSecurity(claims = {
        @Claim(key = "sub", value = "99")
})
class InvoiceResourceTest {

    @InjectMock
    ProcessEngineClient processEngineClient;

    @InjectMock
    @RestClient
    UserServiceClient userServiceClient;

    @BeforeEach
    void setUp() {
        // Kundendaten-Mock für alle Tests
        CustomerDTO customer = new CustomerDTO();
        customer.id = 1L;
        customer.customerNumber = "KD-202612-0001";
        customer.email = "max.mustermann@example.com";
        customer.firstName = "Max";
        customer.lastName = "Mustermann";
        customer.street = "Marienplatz";
        customer.houseNumber = "1";
        customer.zipCode = "80331";
        customer.city = "München";

        Mockito.lenient().when(userServiceClient.getCustomer(any())).thenReturn(customer);
    }

    // =========================================================================
    // Hilfsmethoden
    // =========================================================================

    /**
     * Legt ein Angebot mit dem angegebenen Status und optionalen Positionen an.
     */
    @jakarta.transaction.Transactional
    Offer createOffer(String status, boolean withPositions) {
        Offer offer = new Offer();
        offer.customerId = "1";
        offer.handwerkerId = "99";
        offer.businessKey = "angebot-" + UUID.randomUUID();
        offer.status = status;
        offer.annahmeToken = UUID.randomUUID().toString();
        offer.title = "Badrenovierung";

        if (withPositions) {
            OfferPosition pos1 = new OfferPosition();
            pos1.offer = offer;
            pos1.bezeichnung = "Fliesen";
            pos1.hersteller = "Villeroy";
            pos1.menge = new BigDecimal("10");
            pos1.einheit = "m²";
            pos1.einzelPreis = new BigDecimal("25.00");
            pos1.positionsPreis = new BigDecimal("250.00");
            pos1.reihenfolge = 1;
            pos1.type = OfferPositionType.MATERIAL;
            offer.positions.add(pos1);

            OfferPosition pos2 = new OfferPosition();
            pos2.offer = offer;
            pos2.bezeichnung = "Anfahrtskosten";
            pos2.menge = BigDecimal.ONE;
            pos2.einheit = "pauschal";
            pos2.positionsPreis = new BigDecimal("50.00");
            pos2.reihenfolge = 2;
            pos2.type = OfferPositionType.ANFAHRT;
            offer.positions.add(pos2);

            offer.gesamtPreis = new BigDecimal("300.00");
        }

        if (Offer.STATUS_ANGENOMMEN.equals(status)) {
            offer.snapshot = de.werkmundo.offer.offer.OfferSnapshot.from(
                    offer, userServiceClient.getCustomer(1L));
            Mockito.clearInvocations(userServiceClient);
        }
        offer.persist();
        return offer;
    }

    // =========================================================================
    // INV-2: POST /rechnungen
    // =========================================================================

    /**
     * Happy Path: POST /rechnungen mit gültigem Angebot (Status ANGENOMMEN) → HTTP 201.
     */
    @Test
    void shouldCreateInvoiceFromAngenommenenAngebot() {
        Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
        final String businessKey = offer.businessKey;
        final int positionCount = offer.positions.size();

        Number invoiceId = given()
                .contentType(ContentType.JSON)
                .body("{\"businessKey\": \"" + businessKey + "\"}")
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(201)
                .body("id", notNullValue())
                .body("rechnungsnummer", org.hamcrest.Matchers.nullValue())
                .body("offerBusinessKey", equalTo(businessKey))
                .body("projectName", equalTo("Badrenovierung"))
                .body("kundendaten", notNullValue())
                .body("kundendaten.vorname", equalTo("Max"))
                .body("kundendaten.nachname", equalTo("Mustermann"))
                .body("kundendaten.ort", equalTo("München"))
                .body("kundendaten.kundennummer", equalTo("KD-202612-0001"))
                .body("positions", hasSize(positionCount))
                .extract()
                .path("id");

        assertNotNull(invoiceId);

        // Datenbankprüfung
        QuarkusTransaction.requiringNew().run(() -> {
            Invoice invoice = Invoice.findById(invoiceId.longValue());
            assertNotNull(invoice);
            assertEquals(businessKey, invoice.offerBusinessKey);
            assertEquals("Badrenovierung", invoice.projectName);
            assertEquals(positionCount, invoice.positions.size());
            org.junit.jupiter.api.Assertions.assertNull(invoice.rechnungsnummer);
        });
    }

    @Test
    void shouldSaveProjectNameOnInvoiceDraft() {
        Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
        Number invoiceId = given()
                .contentType(ContentType.JSON)
                .body(Map.of("businessKey", offer.businessKey))
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(201)
                .extract()
                .path("id");

        given()
                .contentType(ContentType.JSON)
                .body(Map.of("projectName", "Neues Projekt"))
                .when()
                .put("/rechnungen/" + invoiceId + "/project-name")
                .then()
                .statusCode(200)
                .body("projectName", equalTo("Neues Projekt"));

        QuarkusTransaction.requiringNew().run(() -> {
            Invoice invoice = Invoice.findById(invoiceId.longValue());
            assertNotNull(invoice);
            assertEquals("Neues Projekt", invoice.projectName);
        });
    }

    /**
     * Rechnungsnummer hat das korrekte Format RE-{JahrMonat}-{NNNN}.
     */
        @Test
        void shouldAssignInvoiceNumbersWhenPreparingSending() {
                Offer firstOffer = createOffer(Offer.STATUS_ANGENOMMEN, false);
                Offer secondOffer = createOffer(Offer.STATUS_ANGENOMMEN, false);

                Number firstId = createInvoiceDraftForNumberTest(firstOffer);
                Number secondId = createInvoiceDraftForNumberTest(secondOffer);

                String firstNumber = prepareInvoiceForNumberTest(firstId);
                String secondNumber = prepareInvoiceForNumberTest(secondId);

                assertNotNull(firstNumber);
                assertNotNull(secondNumber);
                assertTrue(firstNumber.matches("RE-\\d{6}-\\d{4}"));
                assertTrue(secondNumber.matches("RE-\\d{6}-\\d{4}"));
                assertNotEquals(firstNumber, secondNumber);
                assertEquals(firstNumber, prepareInvoiceForNumberTest(firstId));
        }

        private Number createInvoiceDraftForNumberTest(Offer offer) {
                return given()
                        .contentType(ContentType.JSON)
                        .body(Map.of("businessKey", offer.businessKey))
                        .when()
                        .post("/rechnungen")
                        .then()
                        .statusCode(201)
                        .body("rechnungsnummer", org.hamcrest.Matchers.nullValue())
                        .extract()
                        .path("id");
        }

    @Test
    void carriesCategoryDiscountThroughAcceptedSnapshotAndEditableInvoice() {
        Offer offer = createOffer(Offer.STATUS_ENTWURF, false);
        var positions = List.of(
                Map.of("bezeichnung","Material", "menge",2,"einheit","Stk.","einzelPreis",50,"type","MATERIAL"),
                Map.of("bezeichnung","Arbeit", "menge",3,"einheit","Std.","einzelPreis",20,"type","ARBEITSZEIT"),
                Map.of("bezeichnung","Anfahrt", "menge",1,"einheit","Pauschal","einzelPreis",10,"type","ANFAHRT"));
        given().contentType(ContentType.JSON).body(Map.of("positions",positions,"discount",Map.of("rate",10,"target","MATERIAL")))
                .put("/offers/"+offer.businessKey+"/draft-positions").then().statusCode(200)
                .body("gesamtPreis",equalTo(160.0f)).body("discountAmount",equalTo(10.0f));
        var first = given().post("/offers/"+offer.businessKey+"/mail-dispatch-number").then().statusCode(200).extract().jsonPath();
        assertEquals("MATERIAL",first.getString("snapshot.discount.target"));
        given().contentType(ContentType.JSON).body(Map.of("positions",positions,"discount",Map.of("rate",25,"target","ARBEITSZEIT")))
                .put("/offers/"+offer.businessKey+"/draft-positions").then().statusCode(200).body("snapshotReference",nullValue());
        given().contentType(ContentType.JSON).body(Map.of("status","ANGENOMMEN"))
                .put("/offers/"+offer.businessKey+"/status").then().statusCode(200);
        // A later mutable source value must not change the accepted discount.
        QuarkusTransaction.requiringNew().run(() -> {
            Offer saved = Offer.findById(offer.id);
            saved.discountRate = new BigDecimal("99");
        });
        given().get("/offers/"+offer.businessKey).then().statusCode(200)
                .body("discount.rate",equalTo(25.0f)).body("gesamtPreis",equalTo(155.0f));
        var invoice = given().contentType(ContentType.JSON).body(Map.of("businessKey",offer.businessKey))
                .post("/rechnungen").then().statusCode(201).body("discount.target",equalTo("ARBEITSZEIT"))
                .body("gesamtPreis",equalTo(155.0f)).extract().jsonPath();
        long id = invoice.getLong("id");
        var savedPositions = invoice.getList("positions");
        given().contentType(ContentType.JSON).body(Map.of("positions",savedPositions,"discount",Map.of("rate",5,"target","MATERIAL")))
                .put("/rechnungen/"+id+"/positions").then().statusCode(200).body("gesamtPreis",equalTo(165.0f));
        given().get("/offers/"+offer.businessKey).then().statusCode(200).body("discount.rate",equalTo(25.0f));
        given().contentType(ContentType.JSON).body(Map.of("positions",savedPositions,"details",validInvoiceDetails(),"discount",Map.of("rate",5,"target","MATERIAL")))
                .post("/rechnungen/"+id+"/prepare-send").then().statusCode(200).body("rechnungsnummer",notNullValue())
                .body("gesamtPreis",equalTo(165.0f));
        given().contentType(ContentType.JSON).body(Map.of("positions",savedPositions))
                .put("/rechnungen/"+id+"/positions").then().statusCode(409);
        given().get("/rechnungen/"+id).then().statusCode(200).body("discount.rate",equalTo(5.0f));
    }

    @Test
    void savesCashDiscountOnGrossAfterCategoryDiscountAndFreezesItWhenNumbered() {
        Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
        long id = given().contentType(ContentType.JSON).body(Map.of("businessKey",offer.businessKey))
                .post("/rechnungen").then().statusCode(201).body("cashDiscount",nullValue()).extract().jsonPath().getLong("id");
        var details = new java.util.HashMap<>(validInvoiceDetails());
        details.put("invoiceDate","2026-12-28");
        var positions = List.of(Map.of("bezeichnung","Material","menge",1,"einheit","Stk.","einzelPreis",100,"type","MATERIAL"),
                Map.of("bezeichnung","Arbeit","menge",1,"einheit","Std.","einzelPreis",50,"type","ARBEITSZEIT"),
                Map.of("bezeichnung","Anfahrt","menge",1,"einheit","Pauschal","einzelPreis",10,"type","ANFAHRT"));
        var payload = new java.util.HashMap<String,Object>();
        payload.put("positions",positions);payload.put("details",details);
        payload.put("discount",Map.of("rate",10,"target","MATERIAL"));
        payload.put("cashDiscount",Map.of("rate",2,"days",7));
        given().contentType(ContentType.JSON).body(payload).put("/rechnungen/"+id+"/positions").then().statusCode(200)
                .body("gesamtPreis",equalTo(150.0f)).body("cashDiscountDeadline",equalTo("2027-01-04"))
                .body("cashDiscountAmount",equalTo(3.57f)).body("cashDiscountPayable",equalTo(174.93f));
        given().get("/rechnungen/"+id).then().statusCode(200).body("cashDiscount.days",equalTo(7));
        // Both components must follow changes in invoice date / category discount.
        details.put("invoiceDate","2026-12-31");payload.put("cashDiscount",Map.of("rate",2.5,"days",14));
        given().contentType(ContentType.JSON).body(payload).put("/rechnungen/"+id+"/positions").then().statusCode(200)
                .body("cashDiscountDeadline",equalTo("2027-01-14")).body("cashDiscountPayable",equalTo(174.04f));
        payload.put("cashDiscount",null);
        given().contentType(ContentType.JSON).body(payload).put("/rechnungen/"+id+"/positions").then().statusCode(200)
                .body("cashDiscount",nullValue()).body("cashDiscountPayable",nullValue());
        payload.put("cashDiscount",Map.of("rate",2,"days",7));
        String number = given().contentType(ContentType.JSON).body(payload).post("/rechnungen/"+id+"/prepare-send").then().statusCode(200)
                .body("cashDiscountDeadline",equalTo("2027-01-07")).extract().path("rechnungsnummer");
        payload.put("cashDiscount",Map.of("rate",99,"days",1));
        given().contentType(ContentType.JSON).body(payload).put("/rechnungen/"+id+"/positions").then().statusCode(409);
        given().contentType(ContentType.JSON).body(payload).post("/rechnungen/"+id+"/prepare-send").then().statusCode(200)
                .body("rechnungsnummer",equalTo(number)).body("cashDiscount.rate",equalTo(2.0f))
                .body("cashDiscountDeadline",equalTo("2027-01-07"));
    }

    @Test
    void rejectsInvalidCashDiscountAndChecksDeadlineBeforeNumbering() {
        Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
        long id = given().contentType(ContentType.JSON).body(Map.of("businessKey",offer.businessKey))
                .post("/rechnungen").then().statusCode(201).extract().jsonPath().getLong("id");
        String position = "{\"bezeichnung\":\"Test\",\"menge\":1,\"einheit\":\"Stk.\",\"einzelPreis\":100}";
        for (String cash : new String[]{"{\"rate\":0,\"days\":7}","{\"rate\":101,\"days\":7}",
                "{\"rate\":1.001,\"days\":7}","{\"rate\":2,\"days\":0}","{\"rate\":2,\"days\":1.5}",
                "{\"rate\":2}","{\"days\":7}","{\"rate\":2,\"days\":2147483648}"}) {
            given().contentType(ContentType.JSON).body("{\"positions\":["+position+"],\"cashDiscount\":"+cash+"}")
                    .put("/rechnungen/"+id+"/positions").then().statusCode(400);
            given().get("/rechnungen/"+id).then().statusCode(200).body("cashDiscount",nullValue());
        }
        var request = Map.of("positions",List.of(Map.of("bezeichnung","Test","menge",1,"einheit","Stk.","einzelPreis",100)),
                "details",validInvoiceDetails(),"cashDiscount",Map.of("rate",2,"days",2147483647));
        given().contentType(ContentType.JSON).body(request).post("/rechnungen/"+id+"/prepare-send").then().statusCode(422)
                .body("fieldErrors['cashDiscount.days']",notNullValue()).body("invoice.rechnungsnummer",nullValue());
    }

        private Map<String, String> validInvoiceDetails() {
                return Map.of("invoiceDate", "2026-12-06", "serviceDate", "2026-12-01",
                        "name", "Testbetrieb", "street", "Testweg", "houseNumber", "1",
                        "zipCode", "12345", "city", "Berlin", "taxNumber", "123/456/78901");
        }

        @Test
        void processEndpointValidatesStoredDraftBeforeNumberingAndAllowsRetry() {
                Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
                String endpoint = "/rechnungen/" + offer.businessKey + "/erstellen";
                Number id = given().post(endpoint).then().statusCode(422)
                        .body("fieldErrors['details.name']", notNullValue())
                        .body("invoice.rechnungsnummer", nullValue())
                        .extract().path("invoice.id");
                // Der erste Prozessaufruf hat den editierbaren Entwurf trotz Prüfungsfehler gespeichert.
                given().get("/rechnungen/" + id).then().statusCode(200)
                        .body("rechnungsnummer", nullValue()).body("positions", hasSize(2));
                Mockito.verify(processEngineClient, Mockito.never()).sendRechnungsentwurf(
                        Mockito.eq(offer.businessKey), Mockito.anyString(), Mockito.any());

                given().contentType(ContentType.JSON).body(Map.of("details", validInvoiceDetails(),
                        "positions", List.of(Map.of("bezeichnung", "Gespeicherte Änderung", "menge", 0,
                                "einheit", "Stück", "einzelPreis", 15))))
                        .put("/rechnungen/" + id + "/positions").then().statusCode(200);
                given().post(endpoint).then().statusCode(422)
                        .body("fieldErrors['positions[0].menge']", notNullValue())
                        .body("invoice.id", equalTo(id.intValue()))
                        .body("invoice.rechnungsnummer", nullValue());
                Mockito.verify(processEngineClient, Mockito.never()).sendRechnungsentwurf(
                        Mockito.eq(offer.businessKey), Mockito.anyString(), Mockito.any());

                given().contentType(ContentType.JSON).body(Map.of("positions", List.of(Map.of(
                        "bezeichnung", "Korrigierte Position", "menge", 2, "einheit", "Stück", "einzelPreis", 15))))
                        .put("/rechnungen/" + id + "/positions").then().statusCode(200);
                given().post(endpoint).then().statusCode(204);
                Mockito.verify(processEngineClient, Mockito.timeout(2000)).sendRechnungsentwurf(
                        Mockito.eq(offer.businessKey), Mockito.argThat(json -> json.contains("Korrigierte Position")
                                && json.contains("Testbetrieb") && json.contains("RE-")), Mockito.any());
                String number = given().get("/rechnungen/" + id).then().statusCode(200)
                        .body("gesamtPreis", equalTo(30.0f)).extract().path("rechnungsnummer");
                assertNotNull(number);
                // Wiederholungen verwenden den vorhandenen Eintrag auch nach dem Versand.
                given().post(endpoint).then().statusCode(204);
                given().contentType(ContentType.JSON).post("/rechnungen/" + id + "/mark-sent").then().statusCode(200);
                given().post(endpoint).then().statusCode(204);
                given().get("/rechnungen/angebot/" + offer.businessKey).then().statusCode(200)
                        .body("id", equalTo(id.intValue())).body("rechnungsnummer", equalTo(number))
                        .body("sentAt", notNullValue());
                given().contentType(ContentType.JSON).body(Map.of("positions", List.of()))
                        .put("/rechnungen/" + id + "/positions").then().statusCode(409);
        }

        @Test
        void savesChangesBeforeValidationAndAllowsCorrection() {
                Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
                Number id = createInvoiceDraftForNumberTest(offer);
                var invalid = given().contentType(ContentType.JSON)
                        .body(Map.of("details", Map.of("invoiceDate", "2026-02-30"),
                                "kundendaten", Map.of("email", "ungueltig"),
                                "positions", List.of(Map.of("bezeichnung", "", "menge", 0,
                                        "einheit", "", "einzelPreis", -1))))
                        .post("/rechnungen/" + id + "/prepare-send")
                        .then().statusCode(422).extract().jsonPath();
                assertEquals("Gültiges Datum angeben.", invalid.getString("fieldErrors['details.invoiceDate']"));
                assertNotNull(invalid.getString("fieldErrors['details.name']"));
                assertNotNull(invalid.getString("fieldErrors['details.taxNumber']"));
                assertNotNull(invalid.getString("fieldErrors['kundendaten.email']"));
                assertNotNull(invalid.getString("fieldErrors['positions[0].menge']"));
                assertNotNull(invalid.getString("fieldErrors['positions[0].bezeichnung']"));
                assertNotNull(invalid.getString("fieldErrors['positions[0].einheit']"));
                assertNotNull(invalid.getString("fieldErrors['positions[0].einzelPreis']"));
                given().get("/rechnungen/" + id).then().statusCode(200)
                        .body("details.invoiceDate", equalTo("2026-02-30"))
                        .body("kundendaten.email", equalTo("ungueltig"))
                        .body("positions[0].menge", equalTo(0.0f))
                        .body("rechnungsnummer", nullValue());
                // Auch unvollständige Entwürfe können unabhängig von der Ausstellung gespeichert werden.
                given().contentType(ContentType.JSON).body(Map.of("positions", List.of()))
                        .put("/rechnungen/" + id + "/positions").then().statusCode(200);
                given().contentType(ContentType.JSON).body("null")
                        .post("/rechnungen/" + id + "/prepare-send").then().statusCode(422)
                        .body("fieldErrors.positions", notNullValue());
                given().contentType(ContentType.JSON).body(Map.of(
                        "details", validInvoiceDetails(),
                        "kundendaten", Map.of("vorname", "Max", "nachname", "Mustermann",
                                "email", "max@example.com", "strasse", "Testweg", "hausnummer", "1",
                                "plz", "12345", "ort", "Berlin"),
                        "positions", List.of(Map.of("bezeichnung", "Korrigierte Position", "menge", 2,
                                "einheit", "Stück", "einzelPreis", 15))))
                        .post("/rechnungen/" + id + "/prepare-send").then().statusCode(200)
                        .body("rechnungsnummer", notNullValue()).body("gesamtPreis", equalTo(30.0f));
                QuarkusTransaction.requiringNew().run(() -> {
                        Offer source = Offer.findById(offer.id);
                        assertEquals("Fliesen", source.snapshot.positions().getFirst().bezeichnung());
                });
        }

        @Test
        void checksStoredAmountsAndTaxDetailsWithoutReplacingPositions() {
                Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
                Number id = createInvoiceDraftForNumberTest(offer);
                var details = new java.util.HashMap<>(validInvoiceDetails());
                details.put("taxNumber", "keine Nummer");
                details.put("vatId", "DE123");
                given().contentType(ContentType.JSON).body(Map.of("details", details,
                        "positions", List.of(Map.of("bezeichnung", "Material", "menge", 1,
                                "einheit", "Stück", "einzelPreis", 25))))
                        .put("/rechnungen/" + id + "/positions").then().statusCode(200);
                QuarkusTransaction.requiringNew().run(() -> {
                        Invoice stored = Invoice.findById(id.longValue());
                        stored.gesamtPreis = new BigDecimal("999.00");
                });
                given().contentType(ContentType.JSON).body("null")
                        .post("/rechnungen/" + id + "/prepare-send").then().statusCode(422)
                        .body("fieldErrors.gesamtPreis", notNullValue())
                        .body("fieldErrors['details.taxNumber']", notNullValue())
                        .body("fieldErrors['details.vatId']", notNullValue())
                        .body("invoice.rechnungsnummer", nullValue());
                var vatDetails = new java.util.HashMap<>(validInvoiceDetails());
                vatDetails.remove("taxNumber");
                vatDetails.put("vatId", "DE123456789");
                given().contentType(ContentType.JSON).body(Map.of("details", vatDetails,
                        "positions", List.of(Map.of("bezeichnung", "Material", "menge", 1,
                                "einheit", "Stück", "einzelPreis", 25))))
                        .post("/rechnungen/" + id + "/prepare-send").then().statusCode(200);
        }

        @Test
        void rejectsUnstorablePrecisionWithFieldErrorAndKeepsDraft() {
                Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
                Number id = createInvoiceDraftForNumberTest(offer);
                given().contentType(ContentType.JSON).body(Map.of("positions", List.of(Map.of(
                        "bezeichnung", "Material", "menge", new BigDecimal("1.00001"),
                        "einheit", "Stück", "einzelPreis", new BigDecimal("1.001")))))
                        .post("/rechnungen/" + id + "/prepare-send").then().statusCode(422)
                        .body("fieldErrors['positions[0].menge']", notNullValue())
                        .body("fieldErrors['positions[0].einzelPreis']", notNullValue());
                given().get("/rechnungen/" + id).then().statusCode(200)
                        .body("positions", hasSize(2)).body("rechnungsnummer", nullValue());
        }

        @Test
        void reportsOversizedTotalAndTextWithoutDatabaseFailure() {
                Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
                Number id = createInvoiceDraftForNumberTest(offer);
                var position = Map.of("bezeichnung", "Material", "menge", 1,
                        "einheit", "Stück", "einzelPreis", new BigDecimal("6000000000000.00"));
                given().contentType(ContentType.JSON).body(Map.of("positions", List.of(position, position)))
                        .post("/rechnungen/" + id + "/prepare-send").then().statusCode(422)
                        .body("fieldErrors.gesamtPreis", notNullValue());
                var details = new java.util.HashMap<>(validInvoiceDetails());
                details.put("name", "x".repeat(256));
                given().contentType(ContentType.JSON).body(Map.of("details", details, "positions", List.of()))
                        .post("/rechnungen/" + id + "/prepare-send").then().statusCode(422)
                        .body("fieldErrors['details.name']", notNullValue());
                given().get("/rechnungen/" + id).then().statusCode(200)
                        .body("positions", hasSize(2)).body("rechnungsnummer", nullValue());
        }

        private String prepareInvoiceForNumberTest(Number invoiceId) {
                return given()
                        .contentType(ContentType.JSON)
                        .body(Map.of("details", validInvoiceDetails(), "positions", List.of(Map.of(
                                "bezeichnung", "Testposition",
                                "menge", 1,
                                "einheit", "Stück",
                                "einzelPreis", 15
                        ))))
                        .when()
                        .post("/rechnungen/" + invoiceId + "/prepare-send")
                        .then()
                        .statusCode(200)
                        .extract()
                        .path("rechnungsnummer");
        }
        /**
         * Alle OfferPosition-Einträge werden als InvoicePosition-Einträge kopiert.
         */
        @Test
        void shouldCopyAllOfferPositionsToInvoicePositions() {
                Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);

                Number invoiceId = given()
                        .contentType(ContentType.JSON)
                        .body("{\"businessKey\": \"" + offer.businessKey + "\"}")
                        .when()
                        .post("/rechnungen")
                        .then()
                        .statusCode(201)
                        .extract()
                        .path("id");

                QuarkusTransaction.requiringNew().run(() -> {
                Invoice invoice = Invoice.findById(invoiceId.longValue());
                assertNotNull(invoice);
                assertEquals(2, invoice.positions.size());

                InvoicePosition fliesen = invoice.positions.stream()
                        .filter(p -> "Fliesen".equals(p.bezeichnung))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("Position 'Fliesen' fehlt"));

                assertEquals("Villeroy", fliesen.hersteller);
                assertEquals(new BigDecimal("10").setScale(0), fliesen.menge.setScale(0));
                assertEquals("m²", fliesen.einheit);
                assertEquals(new BigDecimal("25.00"), fliesen.einzelPreis);
                assertEquals(new BigDecimal("250.00"), fliesen.positionsPreis);
                assertEquals(OfferPositionType.MATERIAL, fliesen.type);

                assertTrue(invoice.positions.stream()
                        .anyMatch(p -> OfferPositionType.ANFAHRT.equals(p.type)),
                        "Anfahrtskosten-Position muss kopiert werden");
                });
        }

    /**
     * Angebot mit Status != ANGENOMMEN → HTTP 409.
     */
    @Test
    void shouldReturn409WhenOfferNotAngenommen() {
        Offer offer = createOffer(Offer.STATUS_VERSENDET, false);

        given()
                .contentType(ContentType.JSON)
                .body("{\"businessKey\": \"" + offer.businessKey + "\"}")
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(409);

        QuarkusTransaction.requiringNew().run(() ->
                assertEquals(0, Invoice.count("offerBusinessKey", offer.businessKey)));
        Mockito.verify(userServiceClient, Mockito.never()).getCustomer(any());
    }

    @Test
    void shouldRejectForeignAcceptedOfferWithoutCreatingInvoice() {
        Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
        QuarkusTransaction.requiringNew().run(() -> {
            Offer storedOffer = Offer.findById(offer.id);
            storedOffer.handwerkerId = "other-owner";
        });

        given()
                .contentType(ContentType.JSON)
                .body(Map.of("businessKey", offer.businessKey))
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(403);

        QuarkusTransaction.requiringNew().run(() ->
                assertEquals(0, Invoice.count("offerBusinessKey", offer.businessKey)));
        Mockito.verify(userServiceClient, Mockito.never()).getCustomer(any());
    }

    /**
     * Angebot im Status ERFASST → HTTP 409.
     */
    @Test
    void shouldReturn409WhenOfferIsErfasst() {
        Offer offer = createOffer(Offer.STATUS_ERFASST, false);

        given()
                .contentType(ContentType.JSON)
                .body("{\"businessKey\": \"" + offer.businessKey + "\"}")
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(409);
    }

    /**
     * Unbekannter businessKey → HTTP 404.
     */
    @Test
    void shouldReturn404WhenOfferUnknown() {
        given()
                .contentType(ContentType.JSON)
                .body("{\"businessKey\": \"angebot-00000000-0000-0000-0000-000000000000\"}")
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(404);
    }

    /**
     * Fehlender businessKey im Body → HTTP 400 (Bean Validation).
     */
    @Test
    void shouldReturn400WhenBusinessKeyMissing() {
        given()
                .contentType(ContentType.JSON)
                .body("{}")
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(400);
    }

    // =========================================================================
    // INV-3: GET /rechnungen und GET /rechnungen/{id}
    // =========================================================================

    /**
     * GET /rechnungen liefert HTTP 200 mit Liste, sortiert nach erstelltAm DESC.
     */
    @Test
    void shouldGetAllInvoicesSortedByCreatedAtDesc() throws InterruptedException {
        Offer offer1 = createOffer(Offer.STATUS_ANGENOMMEN, false);
        Offer offer2 = createOffer(Offer.STATUS_ANGENOMMEN, false);

        given()
                .contentType(ContentType.JSON)
                .body("{\"businessKey\": \"" + offer1.businessKey + "\"}")
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(201);

        Thread.sleep(50); // sicherstellen dass timestamps unterschiedlich sind

        given()
                .contentType(ContentType.JSON)
                .body("{\"businessKey\": \"" + offer2.businessKey + "\"}")
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(201);

        List<?> invoices = given()
                .when()
                .get("/rechnungen")
                .then()
                .statusCode(200)
                .extract()
                .as(List.class);

        assertTrue(invoices.size() >= 2, "Mindestens 2 Rechnungen erwartet");

        // Neueste muss zuerst kommen (offer2 wurde zuletzt erstellt)
        Map<?, ?> first = (Map<?, ?>) invoices.get(0);
        Map<?, ?> second = (Map<?, ?>) invoices.get(1);

        assertEquals(offer2.businessKey, first.get("offerBusinessKey"));
        assertEquals(offer1.businessKey, second.get("offerBusinessKey"));
    }

    /**
     * GET /rechnungen/{id} liefert HTTP 200 mit Rechnung inkl. Positionen.
     * Kundendaten müssen als JSON-Objekt zurückgegeben werden, nicht als roher String.
     */
    @Test
    void shouldGetInvoiceByIdWithPositionsAndKundendaten() {
        Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);

        Number invoiceId = given()
                .contentType(ContentType.JSON)
                .body("{\"businessKey\": \"" + offer.businessKey + "\"}")
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(201)
                .extract()
                .path("id");

        given()
                .when()
                .get("/rechnungen/" + invoiceId)
                .then()
                .statusCode(200)
                .body("id", equalTo(invoiceId.intValue()))
                .body("rechnungsnummer", org.hamcrest.Matchers.nullValue())
                .body("offerBusinessKey", equalTo(offer.businessKey))
                // kundendaten muss ein Objekt sein, kein roher String
                .body("kundendaten", notNullValue())
                .body("kundendaten.vorname", equalTo("Max"))
                .body("kundendaten.nachname", equalTo("Mustermann"))
                .body("kundendaten.email", equalTo("max.mustermann@example.com"))
                .body("kundendaten.strasse", equalTo("Marienplatz"))
                .body("kundendaten.hausnummer", equalTo("1"))
                .body("kundendaten.plz", equalTo("80331"))
                .body("kundendaten.ort", equalTo("München"))
                .body("positions", hasSize(2));
    }

    /**
     * GET /rechnungen/{id} mit unbekannter ID → HTTP 404.
     */
    @Test
    void shouldReturn404WhenInvoiceNotFound() {
        given()
                .when()
                .get("/rechnungen/999999")
                .then()
                .statusCode(404);
    }

    // =========================================================================
    // INV-4: GET /rechnungen/angebot/{businessKey}
    // =========================================================================

    /**
     * Happy Path: GET /rechnungen/angebot/{businessKey} liefert die zugehörige Rechnung.
     */
    @Test
    void shouldGetInvoiceByOfferBusinessKey() {
        Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);

        // Rechnung anlegen
        given()
                .contentType(ContentType.JSON)
                .body("{\"businessKey\": \"" + offer.businessKey + "\"}")
                .when()
                .post("/rechnungen")
                .then()
                .statusCode(201);

        // Rechnung per businessKey abrufen
        given()
                .when()
                .get("/rechnungen/angebot/" + offer.businessKey)
                .then()
                .statusCode(200)
                .body("offerBusinessKey", equalTo(offer.businessKey))
                .body("rechnungsnummer", org.hamcrest.Matchers.nullValue())
                .body("kundendaten.vorname", equalTo("Max"))
                .body("positions", hasSize(2));
    }

    /**
     * GET /rechnungen/angebot/{businessKey} für ein Angebot ohne Rechnung → HTTP 404.
     */
    @Test
    void shouldReturn404WhenNoInvoiceForBusinessKey() {
        given()
                .when()
                .get("/rechnungen/angebot/angebot-00000000-0000-0000-0000-000000000000")
                .then()
                .statusCode(404);
    }
    @Test
    void concurrentCreationReturnsOneInvoiceAndReusesIssuedInvoice() throws Exception {
        Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
        var ready = new java.util.concurrent.CountDownLatch(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var results = new java.util.ArrayList<java.util.concurrent.Future<Long>>();
            for (int i = 0; i < 2; i++) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, java.util.concurrent.TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Teststart abgelaufen");
                    }
                    return given().contentType(ContentType.JSON)
                            .body(Map.of("businessKey", offer.businessKey))
                            .post("/rechnungen").then().statusCode(201)
                            .extract().jsonPath().getLong("id");
                }));
            }
            assertTrue(ready.await(10, java.util.concurrent.TimeUnit.SECONDS));
            start.countDown();
            Long id = results.get(0).get(30, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(id, results.get(1).get(30, java.util.concurrent.TimeUnit.SECONDS));
            QuarkusTransaction.requiringNew().run(() -> {
                assertEquals(1, Invoice.count("offerBusinessKey", offer.businessKey));
                Invoice invoice = Invoice.findById(id);
                assertEquals(offer.positions.size(), invoice.positions.size());
                invoice.rechnungsnummer = "RE-203-" + UUID.randomUUID();
                invoice.sentAt = java.time.LocalDateTime.now();
            });
            Mockito.clearInvocations(userServiceClient);
            var repeated = given().contentType(ContentType.JSON)
                    .body(Map.of("businessKey", offer.businessKey))
                    .post("/rechnungen").then().statusCode(201).extract().jsonPath();
            assertEquals(id.longValue(), repeated.getLong("id"));
            assertNotNull(repeated.getString("rechnungsnummer"));
            assertNotNull(repeated.getString("sentAt"));
            Mockito.verify(userServiceClient, Mockito.never()).getCustomer(any());
            QuarkusTransaction.requiringNew().run(() ->
                    assertEquals(1, Invoice.count("offerBusinessKey", offer.businessKey)));
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    @Test
    void invoicesOnlyAcceptedStoredVersionAfterCustomerAndOfferChanges() {
        Offer acceptedVersion = createOffer(Offer.STATUS_ENTWURF, true);
        Offer laterDraft = createOffer(Offer.STATUS_ENTWURF, true);
        var prepared = given().post("/offers/" + acceptedVersion.businessKey + "/mail-dispatch-number")
                .then().statusCode(200).extract().jsonPath();
        assertEquals("Max", prepared.getString("snapshot.kundendaten.vorname"));

        CustomerDTO changedCustomer = new CustomerDTO();
        changedCustomer.id = 1L;
        changedCustomer.firstName = "Neue Stammdaten";
        changedCustomer.email = "neu@example.com";
        Mockito.when(userServiceClient.getCustomer(any())).thenReturn(changedCustomer);
        given().contentType(ContentType.JSON)
                .body(Map.of("snapshotReference", prepared.getString("snapshot.reference")))
                .post("/offers/" + acceptedVersion.businessKey + "/mail-dispatch-confirmation")
                .then().statusCode(204);
        given().contentType(ContentType.JSON).body(Map.of("entscheidung", "angenommen"))
                .post("/angebote/annahme/" + acceptedVersion.annahmeToken + "~" + prepared.getString("snapshot.reference"))
                .then().statusCode(200);
        QuarkusTransaction.requiringNew().run(() -> {
            Offer current = Offer.findById(acceptedVersion.id);
            current.positions.getFirst().bezeichnung = "Nachträglich anderer Datenstand";
            current.positions.getFirst().einzelPreis = new BigDecimal("999.00");
            Offer newer = Offer.findById(laterDraft.id);
            newer.positions.stream().filter(p -> Integer.valueOf(1).equals(p.reihenfolge))
                    .findFirst().orElseThrow().bezeichnung = "Neue Angebotsversion";
        });
        Mockito.clearInvocations(userServiceClient);
        given().get("/offers/" + acceptedVersion.businessKey).then().statusCode(200)
                .body("businessKey", equalTo(acceptedVersion.businessKey))
                .body("status", equalTo("ANGENOMMEN"))
                .body("kundendaten.vorname", equalTo("Max"))
                .body("positions[0].bezeichnung", equalTo("Fliesen"));
        var invoice = given().contentType(ContentType.JSON)
                .body(Map.of("businessKey", acceptedVersion.businessKey))
                .post("/rechnungen").then().statusCode(201).extract().jsonPath();
        assertEquals(acceptedVersion.businessKey, invoice.getString("offerBusinessKey"));
        assertEquals("Max", invoice.getString("kundendaten.vorname"));
        assertEquals("Fliesen", invoice.getString("positions[0].bezeichnung"));
        assertEquals(25.0, invoice.getDouble("positions[0].einzelPreis"));
        assertEquals(10.0, invoice.getDouble("positions[0].menge"));
        assertEquals("m²", invoice.getString("positions[0].einheit"));
        assertEquals(300.0, invoice.getDouble("gesamtPreis"));
        long invoiceId = invoice.getLong("id");
        given().contentType(ContentType.JSON).body(Map.of("businessKey", laterDraft.businessKey))
                .post("/rechnungen").then().statusCode(409);
        QuarkusTransaction.requiringNew().run(() -> {
            Invoice saved = Invoice.findById(invoiceId);
            saved.kundeVorname = "Rechnung geändert";
            saved.positions.getFirst().bezeichnung = "Rechnung geändert";
        });
        given().get("/offers/" + acceptedVersion.businessKey).then().statusCode(200)
                .body("kundendaten.vorname", equalTo("Max"))
                .body("positions[0].bezeichnung", equalTo("Fliesen"));
        given().get("/offers/" + laterDraft.businessKey).then().statusCode(200)
                .body("status", equalTo("ENTWURF"))
                .body("positions.bezeichnung", hasItem("Neue Angebotsversion"));
        Mockito.verify(userServiceClient, Mockito.never()).getCustomer(any());
    }

    @Test
    void doesNotInventHistoricalDataForLegacyAcceptedOffer() {
        Offer offer = createOffer(Offer.STATUS_ANGENOMMEN, true);
        QuarkusTransaction.requiringNew().run(() -> {
            Offer stored = Offer.findById(offer.id);
            stored.snapshot = null;
        });
        given().contentType(ContentType.JSON).body(Map.of("businessKey", offer.businessKey))
                .post("/rechnungen").then().statusCode(422);
        QuarkusTransaction.requiringNew().run(() ->
                assertEquals(0, Invoice.count("offerBusinessKey", offer.businessKey)));
        Mockito.verify(userServiceClient, Mockito.never()).getCustomer(any());
    }

    @Test
    void directManualAcceptanceAlsoCapturesCustomerAndPositions() {
        Offer offer = createOffer(Offer.STATUS_ENTWURF, true);
        given().contentType(ContentType.JSON).body(Map.of("status", "ANGENOMMEN"))
                .put("/offers/" + offer.businessKey + "/status").then().statusCode(200);
        Mockito.clearInvocations(userServiceClient);
        given().get("/offers/" + offer.businessKey).then().statusCode(200)
                .body("kundendaten.vorname", equalTo("Max"))
                .body("positions[0].bezeichnung", equalTo("Fliesen"));
        given().contentType(ContentType.JSON).body(Map.of("businessKey", offer.businessKey))
                .post("/rechnungen").then().statusCode(201)
                .body("kundendaten.vorname", equalTo("Max"));
        Mockito.verify(userServiceClient, Mockito.never()).getCustomer(any());
    }

    @Test
    void stalePreparationCannotConfirmAnotherDataStand() {
        Offer offer = createOffer(Offer.STATUS_ENTWURF, true);
        String first = given().post("/offers/" + offer.businessKey + "/mail-dispatch-number")
                .then().statusCode(200).extract().jsonPath().getString("snapshot.reference");
        String second = given().post("/offers/" + offer.businessKey + "/mail-dispatch-number")
                .then().statusCode(200).extract().jsonPath().getString("snapshot.reference");
        assertNotEquals(first, second);
        given().contentType(ContentType.JSON).body(Map.of("snapshotReference", first))
                .post("/offers/" + offer.businessKey + "/mail-dispatch-confirmation")
                .then().statusCode(409);
        given().get("/offers/" + offer.businessKey).then().body("status", equalTo("ENTWURF"));
        given().contentType(ContentType.JSON).body(Map.of("snapshotReference", second))
                .post("/offers/" + offer.businessKey + "/mail-dispatch-confirmation")
                .then().statusCode(204);
        given().contentType(ContentType.JSON).body(Map.of("entscheidung", "angenommen"))
                .post("/angebote/annahme/" + offer.annahmeToken).then().statusCode(409);
        given().get("/angebote/annahme/" + offer.annahmeToken + "~" + first)
                .then().statusCode(409);
        given().contentType(ContentType.JSON).body(Map.of("entscheidung", "angenommen"))
                .post("/angebote/annahme/" + offer.annahmeToken + "~" + first)
                .then().statusCode(409);
        given().contentType(ContentType.JSON).body(Map.of("entscheidung", "angenommen"))
                .post("/angebote/annahme/" + offer.annahmeToken + "~" + second)
                .then().statusCode(200);
    }

    @Test
    void customerChangeInvalidatesPreparedStand() {
        Offer offer = createOffer(Offer.STATUS_ENTWURF, true);
        String reference = given().post("/offers/" + offer.businessKey + "/mail-dispatch-number")
                .then().statusCode(200).extract().jsonPath().getString("snapshot.reference");
        given().contentType(ContentType.JSON).body(Map.of("customerId", 1))
                .put("/offers/" + offer.businessKey + "/customer").then().statusCode(200);
        given().contentType(ContentType.JSON).body(Map.of("snapshotReference", reference))
                .post("/offers/" + offer.businessKey + "/mail-dispatch-confirmation")
                .then().statusCode(409);
        given().get("/offers/" + offer.businessKey).then().body("status", equalTo("ENTWURF"));
    }

}
