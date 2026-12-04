package de.werkmundo.ai.infrastructure.catalog;

import de.werkmundo.ai.application.port.CatalogSearchPort;
import de.werkmundo.ai.domain.ProduktKandidat;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;

import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Produktsuche ueber den echten catalog-service. Aktiv mit {@code CATALOG_MOCK_ENABLED=false}.
 * Fehler werden als "kein Treffer" behandelt (leere Liste), damit die Verarbeitung weiterlaeuft.
 *
 * <p>Der catalog-service verlangt, dass jedes Wort der Anfrage vorkommt (Reihenfolge egal). Eine
 * KI-Bezeichnung wie "Steckdosen Aluminium-Gehaeuse" findet so oft nichts. Daher wird stufenweise
 * gelockert: ganzer Begriff, alle Woerter in Grundform ("steckdosen" → "steckdos"), je ein Wort
 * weniger, einzelne Woerter. Die Treffer werden danach sortiert, wie viele Suchwoerter sie
 * enthalten; die Auswahl trifft danach das LLM (Call 2).
 */
@ApplicationScoped
@Typed(RestCatalogSearch.class)
public class RestCatalogSearch implements CatalogSearchPort {

    private static final Logger LOG = Logger.getLogger(RestCatalogSearch.class);

    /** Hoechstens so viele Suchwoerter werden ausgewertet (die laengsten zuerst). */
    static final int MAX_WORD_SEARCHES = 4;
    /** Treffer pro gelockerter Suche, bevor neu sortiert wird. */
    static final int WORD_SEARCH_LIMIT = 25;

    private static final Set<String> STOPWOERTER = Set.of(
            "und", "oder", "mit", "ohne", "fuer", "für", "der", "die", "das", "den", "dem", "des",
            "von", "aus", "zum", "zur", "ein", "eine", "einer", "einen", "im", "in", "am", "an", "auf",
            "stk", "stück", "stueck", "meter", "neu", "neue", "neuer", "neues");

    private final CatalogSearchClient client;

    public RestCatalogSearch(@RestClient CatalogSearchClient client) {
        this.client = client;
    }

    @Override
    public List<ProduktKandidat> search(String query, int limit, String handwerkerId) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String q = query.strip();
        try {
            List<String> woerter = suchwoerter(q);
            Map<String, ProduktKandidat> alle = new LinkedHashMap<>();
            Set<String> exaktIds = new LinkedHashSet<>();

            // Der catalog-service verlangt, dass ALLE Woerter vorkommen. Daher von streng nach locker:
            // ganzer Begriff → alle Grundformen → je ein Wort weniger → einzelne Woerter.
            for (List<String> stufe : suchstufen(q, woerter)) {
                for (String anfrage : stufe) {
                    List<ProduktKandidat> treffer = remoteSearch(anfrage, anfrage.equals(q) ? limit : WORD_SEARCH_LIMIT,
                            handwerkerId);
                    for (ProduktKandidat k : treffer) {
                        alle.putIfAbsent(schluessel(k), k);
                        if (anfrage.equals(q)) {
                            exaktIds.add(schluessel(k));
                        }
                    }
                }
                if (alle.size() >= limit) {
                    break;
                }
            }

            List<ProduktKandidat> sortiert = rank(new ArrayList<>(alle.values()), woerter, exaktIds, limit);
            LOG.debugf("Katalogsuche '%s' (%s): %d Kandidaten.", q, woerter, sortiert.size());
            return sortiert;
        } catch (RuntimeException e) {
            LOG.warnf("catalog-service-Suche fehlgeschlagen, behandle als 'kein Treffer': %s", e.getMessage());
            return List.of();
        }
    }

    /** Suchanfragen von streng nach locker, jede Stufe eine Liste von Anfragen. */
    static List<List<String>> suchstufen(String query, List<String> woerter) {
        List<List<String>> stufen = new ArrayList<>();
        stufen.add(List.of(query));
        if (woerter.isEmpty()) {
            return stufen;
        }
        String alleWoerter = String.join(" ", woerter);
        if (!alleWoerter.equalsIgnoreCase(query)) {
            stufen.add(List.of(alleWoerter));
        }
        if (woerter.size() >= 3) {
            List<String> ohneEines = new ArrayList<>();
            for (int i = 0; i < woerter.size(); i++) {
                List<String> rest = new ArrayList<>(woerter);
                rest.remove(i);
                ohneEines.add(String.join(" ", rest));
            }
            stufen.add(ohneEines);
        }
        if (woerter.size() >= 2) {
            stufen.add(woerter);
        }
        return stufen;
    }

    private List<ProduktKandidat> remoteSearch(String q, int limit, String handwerkerId) {
        CatalogSearchResponse response = client.search(q, limit, handwerkerId);
        if (response == null || response.candidates() == null) {
            return List.of();
        }
        return response.candidates().stream()
                .filter(Objects::nonNull)
                .map(CatalogCandidateDto::toDomain)
                .toList();
    }

    /**
     * Treffer des ganzen Begriffs zuerst, dann nach Anzahl enthaltener Suchwoerter. Bei Gleichstand
     * bleibt die Reihenfolge des catalog-service erhalten (stabile Sortierung).
     */
    static List<ProduktKandidat> rank(List<ProduktKandidat> kandidaten, List<String> woerter,
                                      Set<String> exaktIds, int limit) {
        record Treffer(ProduktKandidat k, int score) {}
        return kandidaten.stream()
                .map(k -> new Treffer(k, (exaktIds.contains(schluessel(k)) ? 100 : 0) + anzahlTreffer(k, woerter)))
                .sorted(Comparator.comparingInt(Treffer::score).reversed())
                .limit(limit)
                .map(Treffer::k)
                .toList();
    }

    private static int anzahlTreffer(ProduktKandidat k, List<String> woerter) {
        String text = String.join(" ", nn(k.articleNumber()), nn(k.name()), nn(k.description()), nn(k.category()))
                .toLowerCase(Locale.GERMAN);
        int n = 0;
        for (String w : woerter) {
            if (text.contains(w)) {
                n++;
            }
        }
        return n;
    }

    /**
     * Aussagekraeftige Woerter des Suchbegriffs in einfacher Grundform, laengste zuerst.
     * Reine Zahlen/Masse ("15", "mm", "3x1,5") werden weggelassen - sie treffen fast alles.
     */
    static List<String> suchwoerter(String query) {
        Set<String> woerter = new LinkedHashSet<>();
        for (String roh : query.toLowerCase(Locale.GERMAN).split("[^\\p{L}\\p{N}]+")) {
            if (roh.length() < 3 || STOPWOERTER.contains(roh) || !roh.matches(".*\\p{L}{3,}.*")) {
                continue;
            }
            woerter.add(grundform(roh));
        }
        return woerter.stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .limit(MAX_WORD_SEARCHES)
                .toList();
    }

    /** Sehr einfache Pluralreduktion fuer die Teilstringsuche: "schrauben" → "schraub". */
    static String grundform(String wort) {
        for (String endung : List.of("en", "er", "e", "n", "s")) {
            if (wort.endsWith(endung) && wort.length() - endung.length() >= 4) {
                return wort.substring(0, wort.length() - endung.length());
            }
        }
        return wort;
    }

    private static String schluessel(ProduktKandidat k) {
        return k.id() != null ? k.id() : nn(k.articleNumber());
    }

    private static String nn(String s) {
        return s == null ? "" : s;
    }
}
