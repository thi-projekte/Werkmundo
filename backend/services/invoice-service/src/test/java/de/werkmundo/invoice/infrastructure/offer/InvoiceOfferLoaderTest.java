package de.werkmundo.invoice.infrastructure.offer;

import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.WebApplicationException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import de.werkmundo.invoice.domain.InvoiceCustomerSnapshot;

import static org.junit.jupiter.api.Assertions.*;

class InvoiceOfferLoaderTest {

    private static final String BUSINESS_KEY = "offer-test";
    private static final String OWNER = "owner-test";
    private static final String AUTHORIZATION = "Bearer test-token";

    @Test
    void loadsOwnAcceptedOfferAndForwardsAuthorization() {
        OfferResponse expected = offer(OWNER, "ANGENOMMEN");

        OfferServiceClient client = (businessKey, authorization) -> {
            assertEquals(BUSINESS_KEY, businessKey);
            assertEquals(AUTHORIZATION, authorization);
            return expected;
        };

        var loader = new InvoiceOfferLoader(client);

        assertSame(expected, loader.load(
                BUSINESS_KEY, OWNER, AUTHORIZATION));
    }

    @Test
    void rejectsForeignOffer() {
        var loader = new InvoiceOfferLoader(
                (businessKey, authorization) ->
                        offer("other-owner", "ANGENOMMEN"));

        assertThrows(ForbiddenException.class,
                () -> loader.load(BUSINESS_KEY, OWNER, AUTHORIZATION));
    }

    @Test
    void rejectsOfferThatHasNotBeenAccepted() {
        var loader = new InvoiceOfferLoader(
                (businessKey, authorization) ->
                        offer(OWNER, "VERSENDET"));

        WebApplicationException exception = assertThrows(
                WebApplicationException.class,
                () -> loader.load(BUSINESS_KEY, OWNER, AUTHORIZATION));

        assertEquals(409, exception.getResponse().getStatus());
    }

    @Test
    void rejectsMissingAuthorizationBeforeCallingOfferService() {
        var loader = new InvoiceOfferLoader(
                (businessKey, authorization) -> {
                    fail("Ohne Token darf kein Aufruf erfolgen");
                    return null;
                });

        assertThrows(NotAuthorizedException.class,
                () -> loader.load(BUSINESS_KEY, OWNER, null));
    }

    @Test
    void rejectsMismatchedOfferResponse() {
        var loader = new InvoiceOfferLoader(
                (businessKey, authorization) -> new OfferResponse(
                        "different-offer",
                        "ANGENOMMEN",
                        "customer-test",
                        OWNER,
                        List.of(position()), customer()
                ));

        WebApplicationException exception = assertThrows(
                WebApplicationException.class,
                () -> loader.load(BUSINESS_KEY, OWNER, AUTHORIZATION));

        assertEquals(502, exception.getResponse().getStatus());
    }

    @Test
    void rejectsOfferWithoutCustomer() {
        var loader = new InvoiceOfferLoader(
                (businessKey, authorization) -> new OfferResponse(
                        BUSINESS_KEY,
                        "ANGENOMMEN",
                        null,
                        OWNER,
                        List.of(position()), customer()
                ));

        WebApplicationException exception = assertThrows(
                WebApplicationException.class,
                () -> loader.load(BUSINESS_KEY, OWNER, AUTHORIZATION));

        assertEquals(422, exception.getResponse().getStatus());
    }

    @Test
    void rejectsOfferWithoutPositions() {
        var loader = new InvoiceOfferLoader(
                (businessKey, authorization) -> new OfferResponse(
                        BUSINESS_KEY,
                        "ANGENOMMEN",
                        "customer-test",
                        OWNER,
                        List.of(), customer()
                ));

        WebApplicationException exception = assertThrows(
                WebApplicationException.class,
                () -> loader.load(BUSINESS_KEY, OWNER, AUTHORIZATION));

        assertEquals(422, exception.getResponse().getStatus());
    }

    @Test
    void readsCustomerSnapshotFromOfferResponseJson() throws Exception {
        var json = """
                {"businessKey":"offer-test","status":"ANGENOMMEN","customerId":"42",
                 "handwerkerId":"owner-test",
                 "positions":[{"bezeichnung":"Material","menge":2,"einheit":"Stk.",
                               "einzelPreis":12.50,"type":"MATERIAL","reihenfolge":1}],
                 "kundendaten":{"vorname":"Max","nachname":"Mustermann","email":"max@example.com",
                                 "strasse":"Strasse","hausnummer":"1","plz":"85049","ort":"Ingolstadt"}}
                """;
        var source = new com.fasterxml.jackson.databind.ObjectMapper().readValue(json, OfferResponse.class);
        var loaded = new InvoiceOfferLoader((key, auth) -> source)
                .load(BUSINESS_KEY, OWNER, AUTHORIZATION);
        assertEquals(customer(), loaded.kundendaten());
        assertEquals(new BigDecimal("12.50"), loaded.positions().getFirst().einzelPreis());
    }

    private OfferResponse offer(String owner, String status) {
        return new OfferResponse(
                BUSINESS_KEY,
                status,
                "customer-test",
                owner,
                List.of(position()), customer()
        );
    }

    private InvoiceCustomerSnapshot customer() {
        return new InvoiceCustomerSnapshot(
                "Max", "Mustermann", "max@example.com", "Strasse", "1", "85049", "Ingolstadt");
    }

    private OfferPositionResponse position() {
        return new OfferPositionResponse(
                "Testhersteller",
                "Material",
                new BigDecimal("2"),
                "Stk.",
                "catalog-test",
                new BigDecimal("12.50"),
                1,
                "MATERIAL"
        );
    }
}