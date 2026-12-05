package de.werkmundo.ai.infrastructure.catalog;

import de.werkmundo.ai.domain.ProduktKandidat;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RestCatalogSearchTest {

    private final List<String> anfragen = new ArrayList<>();
    private final List<String> handwerker = new ArrayList<>();

    /**
     * Verhaelt sich wie der catalog-service: jedes Wort muss als Teilstring vorkommen, ohne Gross/Klein.
     * Bewusst ein Lambda statt einer Klasse - Quarkus wuerde eine Klasse als Bean aufnehmen.
     */
    private CatalogSearchClient fake(List<CatalogCandidateDto> artikel) {
        return (query, limit, handwerkerId) -> {
            anfragen.add(query);
            handwerker.add(handwerkerId);
            String[] woerter = query.toLowerCase(Locale.ROOT).trim().split("\s+");
            return new CatalogSearchResponse(artikel.stream()
                    .filter(a -> {
                        String text = String.join(" ", a.articleNumber(), a.name(), a.description(), a.category())
                                .toLowerCase(Locale.ROOT);
                        return java.util.Arrays.stream(woerter).allMatch(text::contains);
                    })
                    .limit(limit)
                    .toList());
        };
    }

    private static CatalogCandidateDto a(String id, String nr, String name) {
        return new CatalogCandidateDto(id, nr, name, "", "Stk", "Sanitär");
    }

    private final RestCatalogSearch search = new RestCatalogSearch(fake(List.of(
            a("1", "EV-12", "Eckventil 1/2 Zoll verchromt"),
            a("2", "EV-38", "Eckventil 3/8 Zoll mit Filter"),
            a("3", "KR-15", "Kupferrohr 15x1 mm, 5 m"),
            a("4", "SR-4", "Spanplattenschraube 4x40"),
            a("5", "WB-11", "Wallbox 11 kW"),
            a("6", "GS1022LAN", "Steckdose 1-fach SCHUKO 45x45 aluminium"),
            a("7", "GS1022WHI", "Steckdose 1-fach SCHUKO 45x45 weiß"),
            a("8", "BRA1201", "Blende CEE-Steckdose Aluminium"))));

    @Test
    void ganzerBegriffMitTrefferBrauchtKeineWortsuche() {
        List<ProduktKandidat> treffer = search.search("Wallbox", 15, "hw-1");
        assertEquals(List.of("5"), treffer.stream().map(ProduktKandidat::id).toList());
        assertEquals(List.of("Wallbox"), anfragen);
    }

    @Test
    void pluralUndZusatzwoerterFindenUeberWortsuche() {
        List<ProduktKandidat> treffer = search.search("Eckventile fürs Badezimmer", 15, "hw-1");
        assertEquals(List.of("1", "2"), treffer.stream().map(ProduktKandidat::id).toList());
        assertTrue(anfragen.contains("eckventil"));
        assertTrue(handwerker.stream().allMatch("hw-1"::equals), "Mandant wird immer mitgegeben");
    }

    @Test
    void mehrTrefferWoerterKommenZuerst() {
        List<ProduktKandidat> treffer = search.search("Eckventil Filter", 15, null);
        assertEquals("2", treffer.get(0).id(), "enthaelt beide Woerter");
        assertEquals(2, treffer.size());
    }

    @Test
    void suchwoerterOhneZahlenUndStopwoerter() {
        assertEquals(List.of("kupferrohr"), RestCatalogSearch.suchwoerter("Kupferrohr 15 mm"));
        assertEquals(List.of("eckventil", "schraub"), RestCatalogSearch.suchwoerter("Schrauben und Eckventile"));
        assertEquals(List.of(), RestCatalogSearch.suchwoerter("3 x 15"));
    }

    @Test
    void grundformKuerztNurLangeWoerter() {
        assertEquals("eckventil", RestCatalogSearch.grundform("eckventile"));
        assertEquals("steckdos", RestCatalogSearch.grundform("steckdosen"));
        assertEquals("rohr", RestCatalogSearch.grundform("rohre"));
        assertEquals("kabel", RestCatalogSearch.grundform("kabel"));
    }

    @Test
    void fehlerDesCatalogServiceGibtLeereListe() {
        RestCatalogSearch kaputt = new RestCatalogSearch((q, l, h) -> {
            throw new IllegalStateException("down");
        });
        assertEquals(List.of(), kaputt.search("Kabel", 15, "hw"));
    }

    @Test
    void steckdoseMitAluGehaeuseFindetAluSteckdosenZuerst() {
        List<ProduktKandidat> treffer = search.search("Steckdose Aluminium-Gehäuse", 15, "hw-1");
        assertEquals(List.of("6", "8"), treffer.subList(0, 2).stream().map(ProduktKandidat::id).toList(),
                "Artikel mit Steckdose UND Aluminium vor reinen Steckdosen");
        assertTrue(treffer.stream().anyMatch(k -> k.id().equals("7")), "lockere Stufe liefert weitere Steckdosen");
    }

    @Test
    void suchstufenVonStrengNachLocker() {
        assertEquals(List.of(
                        List.of("Steckdosen Alu Gehäuse"),
                        List.of("steckdos gehäus alu"),
                        List.of("gehäus alu", "steckdos alu", "steckdos gehäus"),
                        List.of("steckdos", "gehäus", "alu")),
                RestCatalogSearch.suchstufen("Steckdosen Alu Gehäuse",
                        RestCatalogSearch.suchwoerter("Steckdosen Alu Gehäuse")));
    }
}
