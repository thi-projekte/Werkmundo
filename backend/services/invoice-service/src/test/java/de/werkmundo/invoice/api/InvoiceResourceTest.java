package de.werkmundo.invoice.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.werkmundo.invoice.domain.InvoiceStatus;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertEquals;

@QuarkusTest
class InvoiceResourceTest {

    @Inject
    ObjectMapper objectMapper;

    @Test
    void keepsDraftStatusAsTextInApiResponse() throws Exception {
        var response = new InvoiceResource.InvoiceDraftResponse(
                UUID.randomUUID(), "offer-test", null, BigDecimal.ONE,
                "EUR", InvoiceStatus.ENTWURF);

        var json = objectMapper.readTree(objectMapper.writeValueAsBytes(response));
        assertEquals("ENTWURF", json.get("status").asText());
    }

    @Test
    void rejectsUnauthenticatedRequest() {
        given()
                .contentType("application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body("""
                        {"businessKey": "offer-test"}
                        """)
                .when()
                .post("/invoices/drafts")
                .then()
                .statusCode(401);
    }

    @Test
    @TestSecurity(user = "employee-test", roles = "EMPLOYEE")
    void rejectsUserWithoutOwnerRole() {
        given()
                .contentType("application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body("""
                        {"businessKey": "offer-test"}
                        """)
                .when()
                .post("/invoices/drafts")
                .then()
                .statusCode(403);
    }

    @Test
    @TestSecurity(user = "owner-test", roles = "OWNER")
    void rejectsMissingBusinessKey() {
        given()
                .contentType("application/json")
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body("{}")
                .when()
                .post("/invoices/drafts")
                .then()
                .statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner-test", roles = "OWNER")
    void rejectsMissingIdempotencyKey() {
        given()
                .contentType("application/json")
                .body("""
                        {"businessKey": "offer-test"}
                        """)
                .when()
                .post("/invoices/drafts")
                .then()
                .statusCode(400);
    }

    @Test
    @TestSecurity(user = "owner-test", roles = "OWNER")
    void rejectsInvalidIdempotencyKey() {
        given()
                .contentType("application/json")
                .header("Idempotency-Key", "kein-gueltiger-schluessel")
                .body("""
                        {"businessKey": "offer-test"}
                        """)
                .when()
                .post("/invoices/drafts")
                .then()
                .statusCode(400);
    }
}
