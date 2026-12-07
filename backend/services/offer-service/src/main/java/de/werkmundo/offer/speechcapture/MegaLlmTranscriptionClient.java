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

    /** Antwort des Modells, wenn keine verstaendliche Sprache in der Aufnahme ist. */
    static final String NO_SPEECH_MARKER = "[KEINE_SPRACHE]";

    /** Nach so vielen Sekunden wird kein weiterer Versuch gestartet (Proxy-Timeout liegt bei 60 s). */
    static final long RETRY_BUDGET_SECONDS = 25;

    /** Obergrenze fuer alle Versuche zusammen, knapp unter dem 60-s-Proxy-Timeout. */
    static final long TOTAL_BUDGET_SECONDS = 55;

    /** Pause vor dem naechsten Modell, nachdem eines mit Fehler abgelehnt hat. */
    static final long RETRY_PAUSE_MILLIS = 500;

    static final String SYSTEM_PROMPT = "Du bist ein Spracherkennungssystem (Speech-to-Text). "
            + "Du schreibst ausschließlich auf, was in der Audiodatei tatsächlich gesprochen wird.";

    // Bewusst OHNE Hinweis auf Handwerk/Material: mit so einem Kontext erfindet Gemini bei Stille
    // oder Rauschen komplette Auftraege (Fliesen, Parkett, ...), getestet am 2026-12-01.
    // Ebenso OHNE Beispielwerte: das fruehere Beispiel "15 Schrauben" kam bei echter
    // Mikrofonaufnahme statt des Gesagten zurueck (2026-12-04).
    static final String PROMPT = """
            Schreibe wortgetreu auf, was in dieser Audioaufnahme auf Deutsch gesagt wird.
            Regeln:
            - Nur die tatsächlich gesprochenen Wörter, vollständig von Anfang bis Ende. Nichts erfinden, nichts ergänzen, nichts weglassen, nichts zusammenfassen.
            - Gesprochene Zahlen schreibst du als Ziffern.
            - Keine Einleitung, kein Kommentar, keine Anführungszeichen.
            - Wenn keine verständliche Sprache zu hören ist (Stille, Rauschen), antworte exakt mit: """
            + NO_SPEECH_MARKER;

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

        List<String> models = attemptModels();
        long start = System.nanoTime();

        TranscriptionException last = null;
        int emptyResults = 0;
        for (int i = 0; i < models.size(); i++) {
            String modelId = models.get(i);
            if (i > 0 && secondsSince(start) > RETRY_BUDGET_SECONDS) {
                // Sonst laeuft der Browser-Request in das 60-s-Proxy-Timeout.
                LOG.warnf("Kein weiterer Transkriptionsversuch, bereits %d s vergangen.", secondsSince(start));
                break;
            }
            if (i > 0 && last != null) {
                pauseBeforeRetry();
            }
            try {
                long remaining = TOTAL_BUDGET_SECONDS - secondsSince(start);
                String transcript = call(modelId, audioData, contentType, (int) Math.min(timeoutSeconds, remaining));
                if (!transcript.isEmpty()) {
                    return transcript;
                }
                // Gemini meldet bei einwandfreier Aufnahme gelegentlich [KEINE_SPRACHE]
                // (getestet 2026-12-04: dieselbe Datei mal erkannt, mal nicht) -> ein zweites Mal versuchen,
                // danach ist die Aufnahme wirklich leer.
                LOG.warnf("MegaLLM-Transkription mit %s: keine Sprache erkannt (Versuch %d/%d).",
                        modelId, i + 1, models.size());
                last = null;
                if (++emptyResults >= 2) {
                    return "";
                }
            } catch (RetryableException e) {
                LOG.warnf("MegaLLM-Transkription mit %s fehlgeschlagen: %s", modelId, e.getMessage());
                last = e;
            }
        }
        if (last != null) {
            throw last;
        }
        return "";
    }

    /**
     * Hauptmodell, dann die Fallbacks (kommagetrennt, z. B. wenn MegaLLM fuer ein Modell
     * "No providers available" meldet); ohne Fallback das Hauptmodell ein zweites Mal.
     */
    List<String> attemptModels() {
        List<String> models = new ArrayList<>();
        models.add(model);
        fallbackModel.ifPresent(list -> {
            for (String m : list.split(",")) {
                String id = m.trim();
                if (!id.isEmpty() && !models.contains(id)) {
                    models.add(id);
                }
            }
        });
        if (models.size() == 1) {
            models.add(model);
        }
        return models;
    }

    /** Kurze Pause, MegaLLM meldet bei Ueberlast "temporarily unavailable. Please retry." */
    void pauseBeforeRetry() {
        try {
            Thread.sleep(RETRY_PAUSE_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static long secondsSince(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos).toSeconds();
    }

    private String call(String modelId, byte[] audioData, String contentType, int callTimeoutSeconds)
            throws TranscriptionException {
        String body = buildRequestBody(modelId, audioData, contentType);
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(apiUrl.replaceAll("/+$", "") + "/chat/completions"))
                .header("Authorization", "Bearer " + apiKey.orElseThrow())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .timeout(Duration.ofSeconds(callTimeoutSeconds))
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (java.net.http.HttpTimeoutException e) {
            // Kein zweiter Versuch: sonst laeuft der Browser-Request in das 60-s-Proxy-Timeout.
            throw new TranscriptionException("MegaLLM antwortet nicht (Timeout nach " + callTimeoutSeconds + " s).", e);
        } catch (IOException e) {
            throw new RetryableException("MegaLLM nicht erreichbar: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TranscriptionException("Transkription wurde unterbrochen.", e);
        }

        int status = response.statusCode();
        if (status == 401 || status == 403) {
            // Key ungueltig: gilt fuer jedes Modell, weitere Versuche sind sinnlos.
            throw new TranscriptionException("MegaLLM HTTP " + status + " (" + modelId + "): " + abbreviate(response.body()));
        }
        if (status != 200) {
            // 429/5xx (ueberlastet, kein Provider) und 400/404 (Modell kann z. B. kein Audio
            // oder ist entfernt): mit dem naechsten Modell weitermachen.
            throw new RetryableException("MegaLLM HTTP " + status + " (" + modelId + "): " + abbreviate(response.body()));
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
        messages.addObject().put("role", "system").put("content", SYSTEM_PROMPT);
        ObjectNode user = messages.addObject();
        user.put("role", "user");
        ArrayNode content = user.putArray("content");
        ObjectNode audioPart = content.addObject();
        audioPart.put("type", "image_url");
        audioPart.putObject("image_url").put("url", dataUri);
        content.addObject().put("type", "text").put("text", PROMPT);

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
            return cleanTranscript(text.isTextual() ? text.asText() : "");
        } catch (IOException e) {
            throw new TranscriptionException("Antwort von MegaLLM nicht lesbar: " + e.getMessage(), e);
        }
    }

    /** Leer, wenn das Modell "keine Sprache" meldet oder nur Zeichen ohne Buchstaben liefert (z. B. "0"). */
    static String cleanTranscript(String raw) {
        String t = raw == null ? "" : raw.trim();
        if (t.contains(NO_SPEECH_MARKER) || !t.matches("(?s).*\\p{L}.*")) {
            return "";
        }
        return t;
    }

    private static String abbreviate(String s) {
        if (s == null) return "";
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    /** Fehler, bei dem das naechste Fallback-Modell probiert wird (HTTP-Fehler ausser 401/403, Netzwerk). */
    static class RetryableException extends TranscriptionException {
        RetryableException(String message) {
            super(message);
        }

        RetryableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
