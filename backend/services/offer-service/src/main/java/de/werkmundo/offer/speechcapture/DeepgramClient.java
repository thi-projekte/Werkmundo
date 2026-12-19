package de.werkmundo.offer.speechcapture;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@ApplicationScoped
public class DeepgramClient {

    @ConfigProperty(name = "deepgram.api-key")
    String apiKey;

    /** nova-3: neuestes Deepgram-Modell fuer Aufnahmen (/v1/listen), unterstuetzt Deutsch. */
    @ConfigProperty(name = "deepgram.model", defaultValue = "nova-3")
    String model;

    @ConfigProperty(name = "deepgram.language", defaultValue = "de")
    String language;

    /**
     * Deepgram braucht fuer lange Aufnahmen (6,5 min) gemessen 6-28 s; mit 10 s brachen lange Aufnahmen ab.
     * MegaLLM startet danach nur noch, wenn Deepgram schnell gescheitert ist
     * ({@link SpeechTranscriber#NEXT_PROVIDER_BUDGET_MS}), damit alles ins 60-s-Proxy-Timeout passt.
     */
    @ConfigProperty(name = "deepgram.timeout-seconds", defaultValue = "40")
    int timeoutSeconds;

    @Inject
    ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public boolean isConfigured() {
        return apiKey != null && !apiKey.trim().isEmpty() && !"changeme".equals(apiKey);
    }

    public String transcribe(byte[] audioData, String contentType) throws DeepgramException {
        if (!isConfigured()) {
            throw new DeepgramException("Deepgram API key is not configured correctly.");
        }

        try {
            String requestContentType = contentType != null ? contentType : "audio/webm";

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(listenUrl()))
                    .header("Authorization", "Token " + apiKey)
                    .header("Content-Type", requestContentType)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(audioData))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() != 200) {
                throw new DeepgramException("Deepgram returned HTTP status code " + response.statusCode() + ": " + response.body());
            }

            return parseTranscript(response.body());

        } catch (IOException e) {
            throw new DeepgramException("Failed to communicate with Deepgram: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DeepgramException("Deepgram transcription was interrupted", e);
        }
    }

    /** smart_format: Zahlen als Ziffern ("3 Meter"), Satzzeichen. */
    String listenUrl() {
        return "https://api.deepgram.com/v1/listen?model=" + model.trim()
                + "&language=" + language.trim() + "&smart_format=true&punctuate=true";
    }

    String parseTranscript(String jsonResponse) throws DeepgramException {
        try {
            DeepgramResponse parsed = objectMapper.readValue(jsonResponse, DeepgramResponse.class);
            if (parsed == null || parsed.results() == null || parsed.results().channels() == null || parsed.results().channels().isEmpty()) {
                return "";
            }

            var channels = parsed.results().channels();
            var alternatives = channels.get(0).alternatives();
            if (alternatives == null || alternatives.isEmpty()) {
                return "";
            }

            String transcript = alternatives.get(0).transcript();
            return transcript != null ? transcript.trim() : "";
        } catch (IOException e) {
            throw new DeepgramException("Failed to parse Deepgram response: " + e.getMessage(), e);
        }
    }
}
