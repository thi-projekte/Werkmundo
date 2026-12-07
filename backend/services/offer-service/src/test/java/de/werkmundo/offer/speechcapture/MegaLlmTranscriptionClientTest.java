package de.werkmundo.offer.speechcapture;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class MegaLlmTranscriptionClientTest {

    private MegaLlmTranscriptionClient client;
    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        client = new MegaLlmTranscriptionClient();
        client.objectMapper = mapper;
        client.apiKey = Optional.empty();
        client.model = "gemini-3-flash-preview";
        client.fallbackModel = Optional.empty();
    }

    @Test
    void requestBodyCarriesAudioAsDataUri() throws Exception {
        byte[] audio = {1, 2, 3, 4};
        JsonNode body = mapper.readTree(client.buildRequestBody("gemini-3-flash-preview", audio, "audio/webm;codecs=opus"));

        assertEquals("gemini-3-flash-preview", body.get("model").asText());
        assertEquals("system", body.path("messages").path(0).path("role").asText());
        JsonNode content = body.path("messages").path(1).path("content");
        assertEquals("image_url", content.path(0).path("type").asText());
        assertEquals("data:audio/webm;base64," + Base64.getEncoder().encodeToString(audio),
                content.path(0).path("image_url").path("url").asText());
        assertEquals("text", content.path(1).path("type").asText());
        assertFalse(content.path(1).path("text").asText().contains("Handwerk"),
                "Kein Fachkontext im Prompt - verleitet das Modell bei Stille zum Erfinden");
        assertFalse(MegaLlmTranscriptionClient.PROMPT.matches("(?s).*\\d.*"),
                "Keine Beispielwerte im Prompt - das Modell gibt sie sonst statt des Gesagten zurueck");
    }

    @Test
    void normalizesMimeType() {
        assertEquals("audio/webm", MegaLlmTranscriptionClient.normalizeMimeType(null));
        assertEquals("audio/mp4", MegaLlmTranscriptionClient.normalizeMimeType("audio/MP4; codecs=mp4a"));
        assertEquals("audio/wav", MegaLlmTranscriptionClient.normalizeMimeType("audio/wav"));
    }

    @Test
    void parsesTranscriptFromChatCompletion() throws Exception {
        String json = """
                {"choices":[{"message":{"role":"assistant","content":"  Ich brauche eine Wallbox.\\n"}}]}
                """;
        assertEquals("Ich brauche eine Wallbox.", client.parseTranscript(json));
    }

    @Test
    void emptyOrMissingContentGivesEmptyTranscript() throws Exception {
        assertEquals("", client.parseTranscript("{\"choices\":[]}"));
        assertEquals("", client.parseTranscript("{\"choices\":[{\"message\":{\"content\":null}}]}"));
    }

    @Test
    void noSpeechMarkerAndNonWordAnswersGiveEmptyTranscript() {
        assertEquals("", MegaLlmTranscriptionClient.cleanTranscript("[KEINE_SPRACHE]"));
        assertEquals("", MegaLlmTranscriptionClient.cleanTranscript(" [KEINE_SPRACHE]\n"));
        assertEquals("", MegaLlmTranscriptionClient.cleanTranscript("0"));
        assertEquals("", MegaLlmTranscriptionClient.cleanTranscript("..."));
        assertEquals("3 Meter Kabel", MegaLlmTranscriptionClient.cleanTranscript(" 3 Meter Kabel "));
        assertEquals("Fünfzehn Schrauben", MegaLlmTranscriptionClient.cleanTranscript("Fünfzehn Schrauben"));
    }

    @Test
    void invalidJsonThrows() {
        assertThrows(TranscriptionException.class, () -> client.parseTranscript("{ invalid"));
    }

    @Test
    void missingKeyThrowsWithoutCallingApi() {
        TranscriptionException e = assertThrows(TranscriptionException.class,
                () -> client.transcribe(new byte[]{1}, "audio/webm"));
        assertTrue(e.getMessage().contains("MEGALLM_API_KEY"));
        assertFalse(client.isConfigured());
    }

    @Test
    void retriesWithFallbackModelOrSameModelTwice() {
        assertEquals(java.util.List.of("gemini-3-flash-preview", "gemini-3-flash-preview"), client.attemptModels());
        client.fallbackModel = Optional.of("gemini-3.5-flash");
        assertEquals(java.util.List.of("gemini-3-flash-preview", "gemini-3.5-flash"), client.attemptModels());
        client.fallbackModel = Optional.of(" gemini-3.6-flash, gemini-3-flash-preview ,,gemini-3.5-flash ");
        assertEquals(java.util.List.of("gemini-3-flash-preview", "gemini-3.6-flash", "gemini-3.5-flash"),
                client.attemptModels());
    }

    /** Fake-MegaLLM: Status je Modell, 200 liefert "Zwei Eckventile". Gibt die angefragten Modelle zurueck. */
    private java.util.List<String> runAgainstFakeServer(java.util.Map<String, Integer> statusByModel,
                                                        java.util.function.Consumer<String> resultSink) throws Exception {
        java.util.List<String> requested = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            String model = mapper.readTree(exchange.getRequestBody()).path("model").asText();
            requested.add(model);
            int status = statusByModel.getOrDefault(model, 200);
            byte[] body = (status == 200
                    ? "{\"choices\":[{\"message\":{\"content\":\"Zwei Eckventile\"}}]}"
                    : "{\"error\":{\"message\":\"No providers available for this model.\"}}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            client.apiKey = Optional.of("test-key");
            client.apiUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            client.timeoutSeconds = 10;
            try {
                resultSink.accept(client.transcribe(new byte[]{1, 2, 3}, "audio/webm"));
            } catch (TranscriptionException e) {
                resultSink.accept("ERROR:" + e.getMessage());
            }
        } finally {
            server.stop(0);
        }
        return requested;
    }

    @Test
    void triesNextModelsUntilOneAnswers() throws Exception {
        client.fallbackModel = Optional.of("gemini-3.6-flash,gemini-3.5-flash-lite,gemini-2.5-pro");
        String[] result = new String[1];
        java.util.List<String> requested = runAgainstFakeServer(java.util.Map.of(
                "gemini-3-flash-preview", 503,
                "gemini-3.6-flash", 503,
                "gemini-3.5-flash-lite", 400), r -> result[0] = r);

        assertEquals("Zwei Eckventile", result[0]);
        assertEquals(java.util.List.of("gemini-3-flash-preview", "gemini-3.6-flash",
                "gemini-3.5-flash-lite", "gemini-2.5-pro"), requested);
    }

    @Test
    void invalidKeyStopsImmediately() throws Exception {
        client.fallbackModel = Optional.of("gemini-3.6-flash");
        String[] result = new String[1];
        java.util.List<String> requested = runAgainstFakeServer(
                java.util.Map.of("gemini-3-flash-preview", 401), r -> result[0] = r);

        assertTrue(result[0].startsWith("ERROR:MegaLLM HTTP 401"), result[0]);
        assertEquals(java.util.List.of("gemini-3-flash-preview"), requested);
    }
}
