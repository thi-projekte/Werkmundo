package de.werkmundo.contracts.processapi;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;

import org.junit.jupiter.api.Test;

/**
 * Prueft den Vertrag mit BPMN im Stub-Modus: Statuscodes und Pflichtfelder.
 */
@QuarkusTest
class ProcessApiStubTest {

    private static final String BK = "angebot-123456";

    @Test
    void positionsermittlungAntwortet202() {
        given().contentType(ContentType.JSON)
                .body("{\"businessKey\":\"" + BK + "\",\"handwerkerId\":\"hw-1\",\"sprachschnipsel\":\"Steckdose tauschen\",\"vorlage\":null}")
                .post("/process-api/ki/positionsermittlung")
                .then().statusCode(202);
    }

    @Test
    void fehlendesPflichtfeldAntwortet400() {
        given().contentType(ContentType.JSON)
                .body("{\"businessKey\":\"" + BK + "\",\"handwerkerId\":\"hw-1\"}")
                .post("/process-api/ki/positionsermittlung")
                .then().statusCode(400)
                .body("fehlercode", equalTo("PFLICHTFELD_FEHLT"));
    }

    @Test
    void angebotsentwurfNimmtJsonStringAn() {
        given().contentType(ContentType.JSON)
                .body("{\"businessKey\":\"" + BK + "\",\"handwerkerId\":\"hw-1\","
                        + "\"angebotspositionen\":\"{\\\"strukturierteAngebotspositionen\\\":{\\\"material\\\":[]}}\"}")
                .post("/process-api/angebote/angebotsentwurf")
                .then().statusCode(204);
    }

    @Test
    void statusaenderungenAntworten204() {
        String body = "{\"businessKey\":\"" + BK + "\",\"handwerkerId\":\"hw-1\"}";
        for (String pfad : new String[] {"leerer-angebotsentwurf", "loeschen", "abgelaufen"}) {
            given().contentType(ContentType.JSON).body(body)
                    .post("/process-api/angebote/" + pfad)
                    .then().statusCode(204);
        }
    }

    @Test
    void dokumentversandPrueftDocumentType() {
        given().contentType(ContentType.JSON)
                .body("{\"businessKey\":\"" + BK + "\",\"handwerkerId\":\"hw-1\",\"documentType\":\"INVOICE\"}")
                .post("/process-api/dokumente/versand")
                .then().statusCode(204);
        given().contentType(ContentType.JSON)
                .body("{\"businessKey\":\"" + BK + "\",\"handwerkerId\":\"hw-1\",\"documentType\":\"ANGEBOT\"}")
                .post("/process-api/dokumente/versand")
                .then().statusCode(400)
                .body("fehlercode", equalTo("UNGUELTIGER_WERT"));
    }

    @Test
    void rechnungsentwurfAntwortet204() {
        given().contentType(ContentType.JSON)
                .body("{\"businessKey\":\"" + BK + "\",\"handwerkerId\":\"hw-1\"}")
                .post("/process-api/rechnungen/rechnungsentwurf")
                .then().statusCode(204);
    }
}
