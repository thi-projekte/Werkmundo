package de.werkmundo.offer.speechcapture;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * Speech-to-Text ueber MegaLLM (OpenAI-kompatible Chat-Completions-API) mit einem
 * audiofaehigen Gemini-Modell. Gleicher Key wie im ai-service ({@code MEGALLM_API_KEY}).
 *
 * <p>MegaLLM bietet kein {@code /audio/transcriptions}; Audio wird stattdessen als
 * Data-URI im {@code image_url}-Teil der Nachricht mitgeschickt (getestet mit
 * audio/webm;codecs=opus aus dem Browser und audio/wav). Das Feld {@code input_audio}
 * wird von MegaLLM verworfen.
 */
@ApplicationScoped
public class MegaLlmTranscriptionClient {

    private static final Logger LOG = Logger.getLogger(MegaLlmTranscriptionClient.class);

    static final String PROMPT = """
            Transkribiere diese Sprachaufnahme wortgetreu auf Deutsch.
            Es handelt sich um die Auftragsbeschreibung eines Handwerkers (Material, Mengen, Tätigkeiten).
            Gib ausschließlich den gesprochenen Text aus, ohne Einleitung, Kommentar oder Anführungszeichen.
            Ist keine Sprache zu hören, gib nichts aus.""";

    @ConfigProperty(name = "megallm.api.key")
    Optional<String> apiKey;

    @ConfigProperty(name = "megallm.api.url", defaultValue = "https://ai.megallm.io/v1")
    String apiUrl;

    @ConfigProperty(name = "speech.megallm.model", defaultValue = "gemini-3-flash-preview")
    String model;

    @ConfigProperty(name = "speech.megallm.model-fallback")
    Optional<String> fallbackModel;

    @ConfigProperty(name = "speech.megallm.timeout-seconds", defaultValue = "50")
    int timeoutSeconds;

    @Inject
    ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public boolean isConfigured() {
        return apiKey.filter(k -> !k.isBlank() && !"changeme".equals(k)).isPresent();
    }

    public String transcribe(byte[] audioData, String contentType) throws TranscriptionException {
        if (!isConfigured()) {
            throw new TranscriptionException("MEGALLM_API_KEY ist am offer-service nicht gesetzt.");
        }

        List<String> models = new ArrayList<>();
        models.add(model);
        fallbackModel.filter(m -> !m.isBlank() && !m.equals(model)).ifPresent(models::add);

        TranscriptionException last = null;
        for (String modelId : models) {
            try {
                return call(modelId, audioData, contentType);
            } catch (RetryableException e) {
                LOG.warnf("MegaLLM-Transkription mit %s fehlgeschlagen: %s", modelId, e.getMessage());
                last = e;
            }
        }
        throw last;
    }

    private String call(String modelId, byte[] audioData, String contentType) throws TranscriptionException {
        String body = buildRequestBody(modelId, audioData, contentType);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(apiUrl.replaceAll("/+$", "") + "/chat/completions"))
                .header("Authorization", "Bearer " + apiKey.orElseThrow())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.net.http.HttpTimeoutException e) {
            // Kein zweiter Versuch: sonst laeuft der Browser-Request in das 60-s-Proxy-Timeout.
            throw new TranscriptionException("MegaLLM antwortet nicht (Timeout nach " + timeoutSeconds + " s).", e);
        } catch (IOException e) {
            throw new RetryableException("MegaLLM nicht erreichbar: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TranscriptionException("Transkription wurde unterbrochen.", e);
        }

        int status = response.statusCode();
        if (status == 429 || status >= 500) {
            throw new RetryableException("MegaLLM HTTP " + status + " (" + modelId + "): " + abbreviate(response.body()));
        }
        if (status != 200) {
            throw new TranscriptionException("MegaLLM HTTP " + status + " (" + modelId + "): " + abbreviate(response.body()));
        }
        return parseTranscript(response.body());
    }

    String buildRequestBody(String modelId, byte[] audioData, String contentType) throws TranscriptionException {
        String mime = normalizeMimeType(contentType);
        String dataUri = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(audioData);

        ObjectNode root = objectMapper.createObjectNode();
        root.put("model", modelId);
        root.put("temperature", 0);
        root.put("reasoning_effort", "low");
        ArrayNode messages = root.putArray("messages");
        ObjectNode user = messages.addObject();
        user.put("role", "user");
        ArrayNode content = user.putArray("content");
        content.addObject().put("type", "text").put("text", PROMPT);
        ObjectNode audioPart = content.addObject();
        audioPart.put("type", "image_url");
        audioPart.putObject("image_url").put("url", dataUri);

        try {
            return objectMapper.writeValueAsString(root);
        } catch (IOException e) {
            throw new TranscriptionException("Anfrage an MegaLLM konnte nicht erstellt werden.", e);
        }
    }

    /** "audio/webm;codecs=opus" -> "audio/webm"; ohne Angabe audio/webm (Standard im Browser). */
    static String normalizeMimeType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return "audio/webm";
        }
        return contentType.split(";", 2)[0].trim().toLowerCase();
    }

    String parseTranscript(String json) throws TranscriptionException {
        try {
            JsonNode root = objectMapper.readTree(json);
            JsonNode text = root.path("choices").path(0).path("message").path("content");
            return text.isTextual() ? text.asText().trim() : "";
        } catch (IOException e) {
            throw new TranscriptionException("Antwort von MegaLLM nicht lesbar: " + e.getMessage(), e);
        }
    }

    private static String abbreviate(String s) {
        if (s == null) return "";
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    /** Fehler, bei dem das Fallback-Modell probiert wird (429, 5xx, Netzwerk). */
    static class RetryableException extends TranscriptionException {
        RetryableException(String message) {
            super(message);
        }

        RetryableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
