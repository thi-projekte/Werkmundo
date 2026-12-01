package de.werkmundo.offer.speechcapture;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.security.TestSecurity;
import io.quarkus.test.security.oidc.Claim;
import io.quarkus.test.security.oidc.OidcSecurity;
import io.restassured.http.ContentType;
import jakarta.ws.rs.core.MediaType;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static io.restassured.RestAssured.given;
import static org.hamcrest.CoreMatchers.is;

@QuarkusTest
@io.quarkus.test.junit.TestProfile(de.werkmundo.offer.api.H2StartupTestProfile.class)
public class SpeechCaptureResourceTest {

    @InjectMock
    SpeechTranscriber transcriber;

    @Test
    @TestSecurity(user = "test-user", roles = {"OWNER"})
    @OidcSecurity(claims = {
            @Claim(key = "sub", value = "99")
    })
    public void testTranscribeSuccess() throws TranscriptionException {
        Mockito.when(transcriber.transcribe(Mockito.any(byte[].class), Mockito.any(String.class)))
                .thenReturn("Das ist ein echtes Transkript.");

        given()
            .multiPart("audio", "audio.webm", "dummy-audio-content".getBytes(), "audio/webm")
        .when()
            .post("/speech-capture/transcribe")
        .then()
            .statusCode(200)
            .contentType(MediaType.APPLICATION_JSON)
            .body("transkript", is("Das ist ein echtes Transkript."));
    }

    @Test
    @TestSecurity(user = "test-user", roles = {"OWNER"})
    @OidcSecurity(claims = {
            @Claim(key = "sub", value = "99")
    })
    public void testTranscribeEmptyTranscript() throws TranscriptionException {
        Mockito.when(transcriber.transcribe(Mockito.any(byte[].class), Mockito.any(String.class)))
                .thenReturn("");

        given()
            .multiPart("audio", "audio.webm", "dummy-audio-content".getBytes(), "audio/webm")
        .when()
            .post("/speech-capture/transcribe")
        .then()
            .statusCode(422);
    }

    @Test
    @TestSecurity(user = "test-user", roles = {"OWNER"})
    @OidcSecurity(claims = {
            @Claim(key = "sub", value = "99")
    })
    public void testTranscribeProviderError() throws TranscriptionException {
        Mockito.when(transcriber.transcribe(Mockito.any(byte[].class), Mockito.any(String.class)))
                .thenThrow(new TranscriptionException("API key invalid or connection timed out"));

        given()
            .multiPart("audio", "audio.webm", "dummy-audio-content".getBytes(), "audio/webm")
        .when()
            .post("/speech-capture/transcribe")
        .then()
            .statusCode(502);
    }

    @Test
    @TestSecurity(user = "test-user", roles = {"OWNER"})
    @OidcSecurity(claims = {
            @Claim(key = "sub", value = "99")
    })
    public void testTranscribeMissingAudio() {
        given()
            .multiPart("notAudio", "value")
        .when()
            .post("/speech-capture/transcribe")
        .then()
            .statusCode(400);
    }

    @Test
    @TestSecurity(user = "test-user", roles = {"OWNER"})
    @OidcSecurity(claims = {
            @Claim(key = "sub", value = "99")
    })
    public void testTranscribeInvalidMimeType() {
        given()
            .multiPart("audio", "test.txt", "some text".getBytes(), "text/plain")
        .when()
            .post("/speech-capture/transcribe")
        .then()
            .statusCode(415);
    }

    @Test
    @TestSecurity(user = "test-user", roles = {"OWNER"})
    @OidcSecurity(claims = {
            @Claim(key = "sub", value = "99")
    })
    public void testTranscribeOctetStreamRejected() {
        given()
            .multiPart("audio", "audio.bin", "some bytes".getBytes(), "application/octet-stream")
        .when()
            .post("/speech-capture/transcribe")
        .then()
            .statusCode(415);
    }

    @Test
    void transcribe_shouldRejectUnauthenticatedUser() {
        given()
                .multiPart("audio", "test.wav", new byte[]{1, 2, 3}, "audio/wav")
                .when()
                .post("/speech-capture/transcribe")
                .then()
                .statusCode(401);
    }

}
