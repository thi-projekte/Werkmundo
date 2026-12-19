package de.werkmundo.ai.application;

import de.werkmundo.ai.application.port.CatalogSearchPort;
import de.werkmundo.ai.application.port.LlmPort;
import de.werkmundo.ai.domain.ErgebnisKi;
import de.werkmundo.ai.domain.Position;
import de.werkmundo.ai.domain.ProduktKandidat;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import org.eclipse.microprofile.context.ManagedExecutor;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * LLM-Call 2 (Produktauswahl): waehlt fuer jede <b>Materialposition</b> ein Katalogprodukt und
 * setzt dessen ID als {@code katalogProduktId}. Leistungspositionen bleiben unveraendert.
 *
 * <p>Pro Position: Kandidaten suchen ({@link CatalogSearchPort}, ohne Preise) → LLM waehlt genau
 * einen oder {@code KEIN_TREFFER}. Die Positionen laufen parallel ({@link ManagedExecutor}),
 * weil grosse Angebote 40-60 Positionen haben koennen.
 *
 * <p><b>Baseline-Fallback:</b> Ohne LLM oder bei einem LLM-Fehler wird der Top-Kandidat der
 * Suche genommen. Dann geht die "kein Treffer"-Faehigkeit verloren - die kann nur der LLM-Pfad.
 */
@ApplicationScoped
public class Call2Selector {

    private static final Logger LOG = Logger.getLogger(Call2Selector.class);
    static final int CANDIDATE_LIMIT = 15;

    private final LlmPort llm;
    private final CatalogSearchPort catalogSearch;
    private final Call2PromptBuilder promptBuilder;
    private final Call2AnswerParser answerParser;
    private final ManagedExecutor executor;
    /**
     * Hoechstens so viele Positionen gleichzeitig. Ohne Grenze schickt ein Angebot mit 40 Positionen
     * 40+ LLM-Anfragen auf einmal, MegaLLM antwortet dann mit 429 und Call 2 faellt fuer viele
     * Positionen auf den Top-Kandidaten zurueck.
     */
    private final Semaphore parallel;

    /** Fuer Tests: ohne Begrenzung. */
    public Call2Selector(LlmPort llm,
                         CatalogSearchPort catalogSearch,
                         Call2PromptBuilder promptBuilder,
                         Call2AnswerParser answerParser,
                         ManagedExecutor executor) {
        this(llm, catalogSearch, promptBuilder, answerParser, executor, Integer.MAX_VALUE);
    }

    @Inject
    public Call2Selector(LlmPort llm,
                         CatalogSearchPort catalogSearch,
                         Call2PromptBuilder promptBuilder,
                         Call2AnswerParser answerParser,
                         ManagedExecutor executor,
                         @ConfigProperty(name = "ai.call2.max-parallel", defaultValue = "8") int maxParallel) {
        this.llm = llm;
        this.catalogSearch = catalogSearch;
        this.promptBuilder = promptBuilder;
        this.answerParser = answerParser;
        this.executor = executor;
        this.parallel = new Semaphore(Math.max(1, maxParallel));
    }

    /**
     * Reichert die Materialpositionen um Katalog-IDs an (parallel).
     *
     * @param handwerkerId Keycloak-ID des Handwerkers, dessen Katalog durchsucht wird (im Mock irrelevant)
     */
    public ErgebnisKi enrich(ErgebnisKi ergebnis, String handwerkerId) {
        return enrich(ergebnis, handwerkerId, Long.MAX_VALUE);
    }

    /**
     * Wie {@link #enrich(ErgebnisKi, String)}, aber hoechstens bis {@code deadlineNanos}
     * ({@link System#nanoTime()}). Positionen, deren Auswahl bis dahin nicht fertig ist, bleiben
     * unveraendert (ohne Katalogartikel) - sie gehen nie verloren.
     */
    public ErgebnisKi enrich(ErgebnisKi ergebnis, String handwerkerId, long deadlineNanos) {
        if (ergebnis == null || ergebnis.strukturierteAngebotspositionen() == null) {
            return ergebnis;
        }
        List<Position> material = ergebnis.strukturierteAngebotspositionen().material();
        if (material.isEmpty()) {
            return ergebnis;
        }

        List<CompletableFuture<Position>> futures = new ArrayList<>(material.size());
        for (Position p : material) {
            futures.add(executor.supplyAsync(() -> begrenzt(p, handwerkerId, deadlineNanos)));
        }
        List<Position> enriched = new ArrayList<>(material.size());
        for (int i = 0; i < futures.size(); i++) {
            enriched.add(ergebnisOderOriginal(futures.get(i), material.get(i), deadlineNanos));
        }

        return ergebnis.withPositionen(ergebnis.strukturierteAngebotspositionen().withMaterial(enriched));
    }

    private Position begrenzt(Position p, String handwerkerId, long deadlineNanos) {
        try {
            if (deadlineNanos == Long.MAX_VALUE) {
                parallel.acquire();
            } else if (!parallel.tryAcquire(Math.max(0, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                // Zeitbudget vorbei, bevor ein Platz frei wurde: Position bleibt ohne Katalogartikel.
                return p;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return p;
        }
        try {
            return selectFor(p, handwerkerId);
        } finally {
            parallel.release();
        }
    }

    static Position ergebnisOderOriginal(CompletableFuture<Position> future, Position original,
                                                 long deadlineNanos) {
        try {
            if (deadlineNanos == Long.MAX_VALUE) {
                return future.join();
            }
            long rest = Math.max(0, deadlineNanos - System.nanoTime());
            return future.get(rest, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            LOG.warnf("Call 2 fuer '%s' nicht rechtzeitig fertig - Position ohne Katalogartikel.",
                    original.bezeichnung());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | RuntimeException e) {
            LOG.warnf("Call 2 fuer '%s' fehlgeschlagen - Position ohne Katalogartikel: %s",
                    original.bezeichnung(), e.getMessage());
        }
        return original;
    }

    /** Waehlt fuer eine einzelne Materialposition das Katalogprodukt. */
    Position selectFor(Position position, String handwerkerId) {
        // Suche nur mit der bezeichnung: eine lange beschreibung drueckt die Trefferzahl auf 0.
        // Die beschreibung bekommt das LLM als Kontext.
        String query = position.bezeichnung() == null ? "" : position.bezeichnung().trim();
        List<ProduktKandidat> candidates = catalogSearch.search(query, CANDIDATE_LIMIT, handwerkerId);

        if (!llm.isConfigured()) {
            if (candidates.isEmpty()) {
                LOG.debugf("Call 2: keine Kandidaten fuer '%s'.", position.bezeichnung());
                return position;
            }
            ProduktKandidat top = candidates.get(0);
            LOG.debugf("Call 2: kein LLM -> Baseline (Top-Kandidat) fuer '%s': %s.",
                    position.bezeichnung(), top.articleNumber());
            return position.withKatalogProduktId(top.id());
        }

        try {
            // Zuerst nur unter den Artikeln, die das gesuchte Produkt SIND ("Steckdose ..."), statt
            // solchen, die es nur erwaehnen ("Anschlussblock 5 Steckdosen", "Blende CEE-Steckdose").
            List<ProduktKandidat> hauptprodukte = hauptprodukte(query, candidates);
            ProduktKandidat chosen = hauptprodukte.isEmpty() ? null : waehle(position, hauptprodukte);
            if (chosen == null && hauptprodukte.size() < candidates.size()) {
                chosen = waehle(position, candidates);
            }
            if (chosen == null) {
                // Katalog nutzt oft andere Fachbegriffe ("FI-Schutzschalter" vs. "Fehlerstrom-
                // Schutzschalter") -> einmal mit alternativen Suchbegriffen des LLM nachsuchen.
                List<ProduktKandidat> alternativ = alternativeKandidaten(position, candidates, handwerkerId);
                if (!alternativ.isEmpty()) {
                    chosen = waehle(position, alternativ);
                }
            }
            if (chosen == null) {
                LOG.debugf("Call 2: kein passender Katalogartikel fuer '%s'.", position.bezeichnung());
                return position;
            }
            LOG.infof("Call 2: '%s' -> %s (%s).", position.bezeichnung(), chosen.articleNumber(), chosen.name());
            return position.withKatalogProduktId(chosen.id());

        } catch (RuntimeException e) {
            if (candidates.isEmpty()) {
                LOG.errorf(e, "Call 2 fehlgeschlagen fuer '%s', keine Kandidaten.", position.bezeichnung());
                return position;
            }
            ProduktKandidat top = candidates.get(0);
            LOG.errorf(e, "Call 2 fehlgeschlagen fuer '%s' -> Baseline Top-Kandidat %s.",
                    position.bezeichnung(), top.articleNumber());
            return position.withKatalogProduktId(top.id());
        }
    }

    /**
     * Kandidaten, deren Name mit dem Produktwort der Bezeichnung beginnt (erstes Wort, ohne
     * Pluralendung): "Steckdose Aluminium" -> "Steckdose 1-fach SCHUKO ... aluminium".
     */
    static List<ProduktKandidat> hauptprodukte(String bezeichnung, List<ProduktKandidat> candidates) {
        String[] teile = bezeichnung.toLowerCase(java.util.Locale.GERMAN).split("[^\\p{L}\\p{N}-]+");
        String kopf = teile.length == 0 ? "" : teile[0];
        if (teile.length > 0 && kopf.isEmpty() && teile.length > 1) {
            kopf = teile[1];
        }
        for (String endung : List.of("en", "n", "e", "s")) {
            if (kopf.endsWith(endung) && kopf.length() - endung.length() >= 4) {
                kopf = kopf.substring(0, kopf.length() - endung.length());
                break;
            }
        }
        if (kopf.length() < 4) {
            return candidates;
        }
        String stamm = kopf;
        return candidates.stream()
                .filter(k -> k.name() != null && k.name().toLowerCase(java.util.Locale.GERMAN).startsWith(stamm))
                .toList();
    }

    /** LLM waehlt aus den Kandidaten; {@code null} bei KEIN_TREFFER oder erfundener Nummer. */
    private ProduktKandidat waehle(Position position, List<ProduktKandidat> candidates) {
        String raw = llm.complete(promptBuilder.systemPrompt(), promptBuilder.userContent(position, candidates));
        String pick = answerParser.parsePick(raw);
        if (Call2AnswerParser.KEIN_TREFFER.equals(pick)) {
            LOG.debugf("Call 2: LLM -> KEIN_TREFFER fuer '%s'.", position.bezeichnung());
            return null;
        }
        ProduktKandidat chosen = findeKandidat(pick, raw, candidates);
        if (chosen == null) {
            LOG.warnf("Call 2: LLM-Auswahl '%s' ist nicht in der Kandidatenliste fuer '%s'.",
                    pick, position.bezeichnung());
        }
        return chosen;
    }

    /**
     * Kandidat zur gewaehlten Nummer: zuerst exakt (ohne Gross/Klein), sonst die laengste
     * Kandidatennummer, die als eigenes Wort in der Antwort steht. So zaehlt auch
     * {@code "articleNumber": "Art.-Nr. MBN116"} oder eine Nummer, die der Parser nicht sauber
     * herausloesen konnte.
     */
    static ProduktKandidat findeKandidat(String pick, String raw, List<ProduktKandidat> candidates) {
        for (ProduktKandidat c : candidates) {
            if (c.articleNumber() != null && pick.equalsIgnoreCase(c.articleNumber().trim())) {
                return c;
            }
        }
        ProduktKandidat imPick = laengsteNummerIn(pick, candidates);
        return imPick != null ? imPick : laengsteNummerIn(raw, candidates);
    }

    private static ProduktKandidat laengsteNummerIn(String antwort, List<ProduktKandidat> candidates) {
        if (antwort == null || antwort.isBlank()) {
            return null;
        }
        String text = antwort.toUpperCase(java.util.Locale.ROOT);
        ProduktKandidat best = null;
        for (ProduktKandidat c : candidates) {
            String nr = c.articleNumber() == null ? "" : c.articleNumber().trim().toUpperCase(java.util.Locale.ROOT);
            if (nr.length() < 3 || (best != null && nr.length() <= best.articleNumber().trim().length())) {
                continue;
            }
            if (java.util.regex.Pattern.compile("(?<![A-Z0-9])" + java.util.regex.Pattern.quote(nr) + "(?![A-Z0-9])")
                    .matcher(text).find()) {
                best = c;
            }
        }
        return best;
    }

    /** Neue Kandidaten zu den Fachbegriffen, die das LLM fuer die Position vorschlaegt. */
    private List<ProduktKandidat> alternativeKandidaten(Position position, List<ProduktKandidat> bisher,
                                                        String handwerkerId) {
        List<String> begriffe = answerParser.parseSuchbegriffe(
                llm.complete(promptBuilder.suchbegriffeSystemPrompt(), promptBuilder.suchbegriffeUserContent(position)));
        java.util.Map<String, ProduktKandidat> neu = new java.util.LinkedHashMap<>();
        java.util.Set<String> schonGesehen = new java.util.HashSet<>();
        bisher.forEach(k -> schonGesehen.add(String.valueOf(k.id())));
        for (String begriff : begriffe) {
            for (ProduktKandidat k : catalogSearch.search(begriff, CANDIDATE_LIMIT, handwerkerId)) {
                if (!schonGesehen.contains(String.valueOf(k.id()))) {
                    neu.putIfAbsent(String.valueOf(k.id()), k);
                }
            }
        }
        LOG.debugf("Call 2: Fachbegriffe %s fuer '%s' -> %d neue Kandidaten.", begriffe, position.bezeichnung(), neu.size());
        return neu.values().stream().limit(CANDIDATE_LIMIT).toList();
    }
}
