package de.werkmundo.ai.application;

import de.werkmundo.ai.application.port.WorkflowNotifier;
import de.werkmundo.ai.domain.AnalyseAuftrag;
import de.werkmundo.ai.domain.ErgebnisKi;

import jakarta.enterprise.context.ApplicationScoped;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.context.ManagedExecutor;
import org.jboss.logging.Logger;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Use-Case "Spracheingabe analysieren": LLM-Call 1 → LLM-Call 2 → Ergebnis an die Process Engine.
 *
 * <p><b>Warum asynchron?</b> Der HTTP-Connector der Process Engine blockiert die Prozess-
 * ausfuehrung waehrend unseres Aufrufs. Erst nach unserer Antwort legt die Engine am folgenden
 * Receive Task die Subscription fuer die Message {@code angebotspositionenEingegangen} an. Deshalb antwortet die
 * api-Schicht sofort mit 202 und die eigentliche Arbeit laeuft hier im Hintergrund
 * ({@link ManagedExecutor}, damit der Quarkus-Kontext erhalten bleibt). Fehler nach der 202
 * koennen nur noch geloggt werden.
 */
@ApplicationScoped
public class AnalyzeVoiceInputUseCase {

    private static final Logger LOG = Logger.getLogger(AnalyzeVoiceInputUseCase.class);

    private final LlmCall1Generator call1;
    private final Call2Selector call2;
    private final WorkflowNotifier workflowNotifier;
    private final ManagedExecutor executor;
    private final long call1TimeoutSeconds;
    private final long budgetSeconds;

    public AnalyzeVoiceInputUseCase(LlmCall1Generator call1,
                                    Call2Selector call2,
                                    WorkflowNotifier workflowNotifier,
                                    ManagedExecutor executor,
                                    @ConfigProperty(name = "ai.call1.timeout-seconds", defaultValue = "28")
                                    long call1TimeoutSeconds,
                                    @ConfigProperty(name = "ai.analyze.budget-seconds", defaultValue = "42")
                                    long budgetSeconds) {
        this.call1 = call1;
        this.call2 = call2;
        this.workflowNotifier = workflowNotifier;
        this.executor = executor;
        this.call1TimeoutSeconds = call1TimeoutSeconds;
        this.budgetSeconds = budgetSeconds;
    }

    /** Startet die Verarbeitung im Hintergrund und kehrt sofort zurueck. */
    public void startAsync(AnalyseAuftrag auftrag) {
        LOG.infof("Starte KI-Verarbeitung %s (businessKey=%s)", auftrag.typ(), auftrag.businessKey());
        executor.runAsync(() -> analysiereUndMelde(auftrag))
                .exceptionally(t -> {
                    Throwable cause = t.getCause() != null ? t.getCause() : t;
                    // Kurze Meldung (z.B. "Process Engine nicht erreichbar"), Stacktrace nur auf DEBUG.
                    LOG.errorf("KI-Verarbeitung fehlgeschlagen (businessKey=%s): %s",
                            auftrag.businessKey(), cause.getMessage());
                    LOG.debug("Details", cause);
                    return null;
                });
    }

    /**
     * Fuehrt Call 1 und Call 2 synchron aus und liefert das Ergebnis (ohne Process Engine).
     *
     * <p><b>Zeitbudget:</b> Das offer-service wartet nur {@code AI_SERVICE_TIMEOUT_MS} (50 s), der
     * Proxy 60 s. Ein einzelner haengender MegaLLM-Aufruf darf das Ergebnis nicht kosten: Call 1 hat
     * hoechstens {@code ai.call1.timeout-seconds}, Call 2 die Restzeit bis
     * {@code ai.analyze.budget-seconds}. Was Call 2 bis dahin nicht schafft, bleibt als Position
     * ohne Katalogartikel erhalten.
     */
    public ErgebnisKi analysiere(AnalyseAuftrag auftrag) {
        // Direktmodus: bei LLM-Fehler kein Wallbox-Beispiel, sondern Fehler -> der offer-service
        // legt das Angebot ohne KI-Positionen an.
        return analysiere(auftrag, false);
    }

    private ErgebnisKi analysiere(AnalyseAuftrag auftrag, boolean stubBeiFehler) {
        long start = System.nanoTime();
        long deadline = start + TimeUnit.SECONDS.toNanos(budgetSeconds);
        ErgebnisKi ergebnis = call1MitTimeout(auftrag, stubBeiFehler);
        LOG.infof("Call 1 nach %d ms (businessKey=%s).",
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start), auftrag.businessKey());
        return call2.enrich(ergebnis, auftrag.handwerkerId(), deadline);
    }

    private ErgebnisKi call1MitTimeout(AnalyseAuftrag auftrag, boolean stubBeiFehler) {
        CompletableFuture<ErgebnisKi> future = executor.supplyAsync(() -> call1.generate(auftrag, stubBeiFehler));
        try {
            return future.get(call1TimeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new LlmException("Die KI hat nicht rechtzeitig geantwortet (Call 1 > "
                    + call1TimeoutSeconds + " s).", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            if (cause instanceof RuntimeException re) {
                throw re;
            }
            throw new LlmException("Call 1 fehlgeschlagen: " + cause.getMessage(), cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("Call 1 unterbrochen.", e);
        }
    }

    /**
     * Process-Engine-Pfad. Ohne API-Key gibt es weiterhin den Stub (lokale Tests). Ein LLM-Fehler
     * liefert aber kein Beispielergebnis mehr, sondern meldet {@code positionsermittlungErfolgreich=false},
     * damit das BPMN-Modell 03 sofort in "Positionsermittlung fehlgeschlagen" laeuft (leerer
     * Angebotsentwurf) statt nach 5 Minuten ueber den Timer.
     */
    void analysiereUndMelde(AnalyseAuftrag auftrag) {
        ErgebnisKi ergebnis;
        try {
            ergebnis = analysiere(auftrag, false);
        } catch (RuntimeException e) {
            workflowNotifier.sendeFehlschlag(auftrag.businessKey(), e.getMessage());
            return;
        }
        workflowNotifier.sendeErgebnis(auftrag.businessKey(), ergebnis);
    }
}
