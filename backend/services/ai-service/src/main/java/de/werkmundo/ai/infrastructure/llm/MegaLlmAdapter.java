package de.werkmundo.ai.infrastructure.llm;

import de.werkmundo.ai.application.LlmException;
import de.werkmundo.ai.application.port.LlmPort;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.context.ManagedExecutor;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.Optional;

/**
 * {@link LlmPort}-Implementierung fuer MegaLLM.
 *
 * <ul>
 *   <li>HTTP 429/5xx und Timeouts → bis zu {@value #MAX_RETRIES} Retries mit Backoff (1s, 2s, 4s).</li>
 *   <li><b>Modell-Fallback:</b> scheitert ein Modell (z.B. 503 "No providers available" fuer die ganze
 *       Gemini-Familie), wird das naechste aus {@code megallm.model.fallback} (kommagetrennt) versucht.
 *       Mit mehreren Modellen kein Retry je Modell; kuerzlich ausgefallene Modelle kommen
 *       {@value #MODEL_COOLDOWN_MS} ms lang zuletzt dran; 401/403 (Key ungueltig) bricht sofort ab.</li>
 *   <li><b>Paralleler Fallback:</b> Antwortet ein Modell nach {@code megallm.hedge-after-ms} noch nicht,
 *       startet das naechste Modell zusaetzlich; die erste gueltige Antwort gewinnt. Vorher hing ein Modell
 *       bis zum Lese-Timeout (25 s) und danach war keine Zeit mehr fuer einen Fallback.</li>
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
    /**
     * So lange wird ein Modell nach 503/429/Timeout ans Ende der Liste gestellt. Call 2 laeuft pro
     * Position parallel: ohne diese Sperre fragt jeder Thread erst alle ausgefallenen Modelle an, und
     * MegaLLM lehnt danach wegen der Anfrageflut alles mit 429 ab (Logs vom 2026-12-07).
     */
    static final long MODEL_COOLDOWN_MS = 60_000;
    private static final double TEMPERATURE = 0.2;
    private static final int MAX_ERROR_CHARS = 300;

    private final MegaLlmClient client;
    private final Optional<String> apiKey;
    private final String model;
    private final Optional<String> fallbackModel;
    private final long backoffBaseMs;
    /** Modell -> System.nanoTime(), bis zu dem es nach hinten sortiert wird. */
    private final Map<String, Long> cooldownUntil = new ConcurrentHashMap<>();
    private final Executor executor;
    private final long hedgeAfterMs;

    /** Fuer Tests: synchron, ohne parallelen Fallback. */
    public MegaLlmAdapter(MegaLlmClient client, Optional<String> apiKey, String model,
                          Optional<String> fallbackModel, long backoffBaseMs) {
        this(client, apiKey, model, fallbackModel, backoffBaseMs, Runnable::run, Long.MAX_VALUE);
    }

    @Inject
    public MegaLlmAdapter(@RestClient MegaLlmClient client,
                          @ConfigProperty(name = "megallm.api.key") Optional<String> apiKey,
                          @ConfigProperty(name = "megallm.model.default") String model,
                          @ConfigProperty(name = "megallm.model.fallback") Optional<String> fallbackModel,
                          @ConfigProperty(name = "megallm.retry.backoff-ms", defaultValue = "1000") long backoffBaseMs,
                          ManagedExecutor managedExecutor,
                          @ConfigProperty(name = "megallm.hedge-after-ms", defaultValue = "10000") long hedgeAfterMs) {
        this(client, apiKey, model, fallbackModel, backoffBaseMs, (Executor) managedExecutor, hedgeAfterMs);
    }

    MegaLlmAdapter(MegaLlmClient client, Optional<String> apiKey, String model, Optional<String> fallbackModel,
                   long backoffBaseMs, Executor executor, long hedgeAfterMs) {
        this.client = client;
        this.apiKey = apiKey;
        this.model = model;
        this.fallbackModel = fallbackModel;
        this.backoffBaseMs = backoffBaseMs;
        this.executor = executor;
        this.hedgeAfterMs = hedgeAfterMs <= 0 ? Long.MAX_VALUE : hedgeAfterMs;
    }

    /** Ergebnis eines Versuchs mit einem Modell: Antwort oder Fehler. */
    private record Versuch(String modelId, String content, RuntimeException fehler) {}

    @Override
    public boolean isConfigured() {
        return apiKey.filter(k -> !k.isBlank()).isPresent();
    }

    @Override
    public String complete(String systemPrompt, String userContent) {
        if (!isConfigured()) {
            throw new LlmException("MEGALLM_API_KEY ist nicht gesetzt.");
        }
        List<String> models = modelsInTryOrder();
        // Mit mehreren Modellen sofort zum naechsten wechseln, statt auf eines zu warten.
        int retriesPerModel = models.size() > 1 ? 0 : MAX_RETRIES;
        long start = System.nanoTime();

        ExecutorCompletionService<Versuch> laufend = new ExecutorCompletionService<>(executor);
        int naechstes = 0;
        int aktiv = 0;
        RuntimeException last = null;
        starte(laufend, models.get(naechstes++), systemPrompt, userContent, retriesPerModel);
        aktiv++;

        while (aktiv > 0) {
            Future<Versuch> fertig;
            try {
                fertig = laufend.poll(hedgeAfterMs, TimeUnit.MILLISECONDS);
                if (fertig == null) {
                    if (naechstes < models.size() && elapsedMs(start) <= MODEL_SWITCH_BUDGET_MS) {
                        // Modell haengt: naechstes zusaetzlich starten, das schnellere gewinnt. Das
                        // haengende kommt in die Sperrzeit, damit Folgeaufrufe (Call 2) es nicht zuerst fragen.
                        String haengt = models.get(naechstes - 1);
                        cooldownUntil.put(haengt, System.nanoTime() + MODEL_COOLDOWN_MS * 1_000_000);
                        LOG.warnf("Modell %s antwortet nach %d ms noch nicht - starte parallel %s.",
                                haengt, elapsedMs(start), models.get(naechstes));
                        starte(laufend, models.get(naechstes++), systemPrompt, userContent, retriesPerModel);
                        aktiv++;
                        continue;
                    }
                    fertig = laufend.take();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new LlmException("MegaLLM-Aufruf unterbrochen.", e);
            }
            aktiv--;
            Versuch v = ergebnis(fertig);
            if (v.content() != null) {
                cooldownUntil.remove(v.modelId());
                return v.content();
            }
            if (v.fehler() instanceof KeyRejectedException) {
                throw v.fehler();
            }
            last = v.fehler();
            cooldownUntil.put(v.modelId(), System.nanoTime() + MODEL_COOLDOWN_MS * 1_000_000);
            if (aktiv == 0 && naechstes < models.size()) {
                if (elapsedMs(start) > MODEL_SWITCH_BUDGET_MS) {
                    LOG.warnf("Kein weiteres Modell mehr versucht, bereits %d ms vergangen.", elapsedMs(start));
                    break;
                }
                LOG.warnf("Modell %s fehlgeschlagen (%s) - weiter mit %s.",
                        v.modelId(), last.getMessage(), models.get(naechstes));
                starte(laufend, models.get(naechstes++), systemPrompt, userContent, retriesPerModel);
                aktiv++;
            } else if (aktiv > 0) {
                LOG.warnf("Modell %s fehlgeschlagen (%s) - warte auf das parallel laufende Modell.",
                        v.modelId(), last.getMessage());
            }
        }
        throw last != null ? last : new LlmException("Kein MegaLLM-Modell konfiguriert.");
    }

    private void starte(ExecutorCompletionService<Versuch> laufend, String modelId, String systemPrompt,
                        String userContent, int retries) {
        laufend.submit(() -> {
            try {
                return new Versuch(modelId, completeWith(modelId, systemPrompt, userContent, retries), null);
            } catch (RuntimeException e) {
                return new Versuch(modelId, null, e);
            }
        });
    }

    private static Versuch ergebnis(Future<Versuch> fertig) {
        try {
            return fertig.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("MegaLLM-Aufruf unterbrochen.", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            return new Versuch("?", null, cause instanceof RuntimeException re ? re
                    : new LlmException(cause.getMessage(), cause));
        }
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

    /** {@link #models()}, aber Modelle in der Sperrzeit (kuerzlich ausgefallen) ans Ende. */
    List<String> modelsInTryOrder() {
        long now = System.nanoTime();
        List<String> ready = new ArrayList<>();
        List<String> cooling = new ArrayList<>();
        for (String m : models()) {
            Long until = cooldownUntil.get(m);
            if (until != null && until - now > 0) {
                cooling.add(m);
            } else {
                ready.add(m);
            }
        }
        ready.addAll(cooling);
        return ready;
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
