package de.werkmundo.ai.infrastructure.llm;

import de.werkmundo.ai.application.LlmException;
import de.werkmundo.ai.application.port.LlmPort;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * {@link LlmPort}-Implementierung fuer MegaLLM.
 *
 * <ul>
 *   <li>HTTP 429/5xx und Timeouts → bis zu {@value #MAX_RETRIES} Retries mit Backoff (1s, 2s, 4s).</li>
 *   <li><b>Modell-Fallback:</b> scheitert ein Modell (z.B. 503 "No providers available" fuer die ganze
 *       Gemini-Familie), wird das naechste aus {@code megallm.model.fallback} (kommagetrennt) versucht.
 *       Mit mehreren Modellen nur 1 Retry je Modell; 401/403 (Key ungueltig) bricht sofort ab.</li>
 *   <li>Leere Antwort → {@link LlmException}.</li>
 * </ul>
 *
 * <p>Blockiert den aufrufenden Thread (Backoff per {@link Thread#sleep}) - gewollt, da der Aufruf
 * im Hintergrund-Teil des Use-Cases laeuft.
 */
@ApplicationScoped
public class MegaLlmAdapter implements LlmPort {

    private static final Logger LOG = Logger.getLogger(MegaLlmAdapter.class);
    static final int MAX_RETRIES = 3;
    /** Danach wird kein weiteres Modell mehr gestartet (Call 1 hat insgesamt ai.call1.timeout-seconds = 28 s). */
    static final long MODEL_SWITCH_BUDGET_MS = 20_000;
    private static final double TEMPERATURE = 0.2;
    private static final int MAX_ERROR_CHARS = 300;

    private final MegaLlmClient client;
    private final Optional<String> apiKey;
    private final String model;
    private final Optional<String> fallbackModel;
    private final long backoffBaseMs;

    public MegaLlmAdapter(@RestClient MegaLlmClient client,
                          @ConfigProperty(name = "megallm.api.key") Optional<String> apiKey,
                          @ConfigProperty(name = "megallm.model.default") String model,
                          @ConfigProperty(name = "megallm.model.fallback") Optional<String> fallbackModel,
                          @ConfigProperty(name = "megallm.retry.backoff-ms", defaultValue = "1000") long backoffBaseMs) {
        this.client = client;
        this.apiKey = apiKey;
        this.model = model;
        this.fallbackModel = fallbackModel;
        this.backoffBaseMs = backoffBaseMs;
    }

    @Override
    public boolean isConfigured() {
        return apiKey.filter(k -> !k.isBlank()).isPresent();
    }

    @Override
    public String complete(String systemPrompt, String userContent) {
        if (!isConfigured()) {
            throw new LlmException("MEGALLM_API_KEY ist nicht gesetzt.");
        }
        List<String> models = models();
        // Mit mehreren Modellen lieber schnell zum naechsten wechseln, statt lange auf eines zu warten.
        int retriesPerModel = models.size() > 1 ? 1 : MAX_RETRIES;
        long start = System.nanoTime();

        RuntimeException last = null;
        for (int i = 0; i < models.size(); i++) {
            String modelId = models.get(i);
            if (i > 0 && elapsedMs(start) > MODEL_SWITCH_BUDGET_MS) {
                LOG.warnf("Kein weiteres Modell mehr versucht, bereits %d ms vergangen.", elapsedMs(start));
                break;
            }
            try {
                return completeWith(modelId, systemPrompt, userContent, retriesPerModel);
            } catch (KeyRejectedException e) {
                throw e;
            } catch (RuntimeException e) {
                last = e;
                if (i + 1 < models.size()) {
                    LOG.warnf("Modell %s fehlgeschlagen (%s) - weiter mit %s.",
                            modelId, e.getMessage(), models.get(i + 1));
                }
            }
        }
        throw last != null ? last : new LlmException("Kein MegaLLM-Modell konfiguriert.");
    }

    /** Primaermodell, dann die Fallbacks (kommagetrennt), ohne Duplikate. */
    List<String> models() {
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
        return models;
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** Ein Aufruf gegen genau ein Modell, inkl. Retry bei transienten Fehlern. */
    private String completeWith(String modelId, String systemPrompt, String userContent, int maxRetries) {
        ChatRequest request = new ChatRequest(modelId,
                List.of(new ChatRequest.Message("system", systemPrompt),
                        new ChatRequest.Message("user", userContent)),
                TEMPERATURE);

        for (int attempt = 1; ; attempt++) {
            int status;
            String error;
            try (Response response = client.complete("Bearer " + apiKey.orElseThrow(), request)) {
                status = response.getStatus();
                if (status >= 200 && status < 300) {
                    ChatResponse body = response.readEntity(ChatResponse.class);
                    String content = body != null ? body.firstContent() : null;
                    if (content == null || content.isBlank()) {
                        throw new LlmException("MegaLLM lieferte eine leere Antwort (" + modelId + ").");
                    }
                    return content;
                }
                error = readError(response);
            } catch (WebApplicationException e) {
                // Der REST-Client wirft bei Status >= 400 je nach Konfiguration schon selbst.
                status = e.getResponse() != null ? e.getResponse().getStatus() : 500;
                error = e.getMessage();
            } catch (ProcessingException e) {
                if (attempt <= maxRetries) {
                    LOG.warnf("MegaLLM nicht erreichbar (%s, Versuch %d/%d): %s", modelId, attempt, maxRetries + 1, e.getMessage());
                    backoff(attempt);
                    continue;
                }
                throw new LlmException("MegaLLM nicht erreichbar (Timeout/Netzwerk): " + e.getMessage(), e);
            }

            if (status == 401 || status == 403) {
                // Key ungueltig: gilt fuer jedes Modell.
                throw new KeyRejectedException("MegaLLM HTTP " + status + " (" + modelId + "): " + error);
            }
            if (isTransient(status) && attempt <= maxRetries) {
                LOG.warnf("MegaLLM HTTP %d (%s, Versuch %d/%d) - neuer Versuch.", status, modelId, attempt, maxRetries + 1);
                backoff(attempt);
                continue;
            }
            throw new LlmException("MegaLLM HTTP " + status + " (" + modelId + "): " + error);
        }
    }

    private static boolean isTransient(int status) {
        return status == 429 || status >= 500;
    }

    private void backoff(int attempt) {
        try {
            Thread.sleep(backoffBaseMs * (1L << (attempt - 1)));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new LlmException("Waehrend des Backoffs unterbrochen.", ie);
        }
    }

    private static String readError(Response response) {
        try {
            String body = response.readEntity(String.class);
            if (body == null) {
                return "";
            }
            return body.length() > MAX_ERROR_CHARS ? body.substring(0, MAX_ERROR_CHARS) : body;
        } catch (RuntimeException e) {
            return "<Fehlertext nicht lesbar>";
        }
    }

    /** Key abgelehnt: kein weiteres Modell versuchen. */
    static class KeyRejectedException extends LlmException {
        KeyRejectedException(String message) {
            super(message);
        }
    }
}
