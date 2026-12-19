package de.werkmundo.ai.application;

import com.fasterxml.jackson.databind.ObjectMapper;

import de.werkmundo.ai.application.port.CatalogSearchPort;
import de.werkmundo.ai.application.port.LlmPort;
import de.werkmundo.ai.domain.Position;
import de.werkmundo.ai.domain.ProduktKandidat;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** Auswahl-Logik von LLM-Call 2 pro Position (ohne Executor). */
class Call2SelectorTest {

    private CatalogSearchPort catalog;
    private LlmPort llm;
    private Call2Selector selector;

    private static final Position POSITION = new Position("Feinsteinzeug 60x60", "Bodenfliese", 15.0, "m2");
    private static final List<ProduktKandidat> KANDIDATEN = List.of(
            new ProduktKandidat("1001", "FLI-1001", "Feinsteinzeug Eiche", "desc", "m2", "Fliesen"),
            new ProduktKandidat("1002", "FLI-1002", "Feinsteinzeug Beton", "desc", "m2", "Fliesen"));

    @BeforeEach
    void setUp() {
        catalog = Mockito.mock(CatalogSearchPort.class);
        llm = Mockito.mock(LlmPort.class);
        selector = new Call2Selector(llm, catalog, new Call2PromptBuilder(new PromptTemplates()),
                new Call2AnswerParser(new ObjectMapper()), null);
        when(catalog.search(anyString(), anyInt(), any())).thenReturn(KANDIDATEN);
    }

    @Test
    void ohneLlm_nimmtTopKandidat() {
        when(llm.isConfigured()).thenReturn(false);
        assertEquals("1001", selector.selectFor(POSITION, "hw-1").katalogProduktId());
    }

    @Test
    void mitLlm_nimmtGewaehltenKandidat() {
        when(llm.isConfigured()).thenReturn(true);
        when(llm.complete(anyString(), anyString())).thenReturn("{\"articleNumber\":\"FLI-1002\"}");
        assertEquals("1002", selector.selectFor(POSITION, "hw-1").katalogProduktId());
    }

    @Test
    void mitLlm_keinTreffer_laesstPositionOhneId() {
        when(llm.isConfigured()).thenReturn(true);
        when(llm.complete(anyString(), anyString())).thenReturn("{\"articleNumber\":\"KEIN_TREFFER\"}");
        assertNull(selector.selectFor(POSITION, "hw-1").katalogProduktId());
    }

    @Test
    void mitLlm_erfundeneNummer_wirdVerworfen() {
        when(llm.isConfigured()).thenReturn(true);
        when(llm.complete(anyString(), anyString())).thenReturn("{\"articleNumber\":\"FLI-9999\"}");
        assertNull(selector.selectFor(POSITION, "hw-1").katalogProduktId());
    }

    @Test
    void llmFehler_nimmtTopKandidat() {
        when(llm.isConfigured()).thenReturn(true);
        when(llm.complete(anyString(), anyString())).thenThrow(new LlmException("timeout"));
        assertEquals("1001", selector.selectFor(POSITION, "hw-1").katalogProduktId());
    }

    @Test
    void keineKandidaten_lassenPositionUnveraendert() {
        when(catalog.search(anyString(), anyInt(), any())).thenReturn(List.of());
        Position result = selector.selectFor(new Position("Exotenartikel", "gibt es nicht", 1.0, "Stk"), "hw-1");
        assertNull(result.katalogProduktId());
        assertEquals("Exotenartikel", result.bezeichnung());
    }

    @Test
    void ohneTreffer_suchtMitFachbegriffenDesLlmNach() {
        Position fi = new Position("FI-Schutzschalter", null, 1.0, "Stk");
        ProduktKandidat rcd = new ProduktKandidat("2001", "CDA440D", "Fehlerstrom-Schutzschalter 4P 40A 30mA", "", "Stk", "");
        when(catalog.search(anyString(), anyInt(), any())).thenReturn(List.of());
        when(catalog.search(org.mockito.ArgumentMatchers.eq("Fehlerstrom-Schutzschalter"), anyInt(), any()))
                .thenReturn(List.of(rcd));
        when(llm.isConfigured()).thenReturn(true);
        when(llm.complete(anyString(), anyString())).thenAnswer(inv -> {
            String user = inv.getArgument(1);
            return user.contains("KANDIDATEN")
                    ? "{\"articleNumber\":\"CDA440D\"}"
                    : "{\"suchbegriffe\":[\"Fehlerstrom-Schutzschalter\",\"RCD\"]}";
        });
        assertEquals("2001", selector.selectFor(fi, "hw-1").katalogProduktId());
    }

    @Test
    void suchbegriffeWerdenRobustGelesen() {
        Call2AnswerParser parser = new Call2AnswerParser(new ObjectMapper());
        assertEquals(List.of("Ausschalter", "Wechselschalter"),
                parser.parseSuchbegriffe("```json\n{\"suchbegriffe\": [\"Ausschalter\", \"Wechselschalter\", \"Ausschalter\"]}\n```"));
        assertEquals(List.of(), parser.parseSuchbegriffe("kein json"));
    }

    @Test
    void waehltZuerstUnterArtikelnDieDasProduktSind() {
        Position dose = new Position("Steckdose Aluminium", "5 Steckdosen mit Alugehaeuse", 5.0, "Stk");
        when(catalog.search(anyString(), anyInt(), any())).thenReturn(List.of(
                new ProduktKandidat("1", "NRS0005B00", "Anschlussblock 5 Steckdosen Aluminium eloxiert", "", "Stk", ""),
                new ProduktKandidat("2", "GS1022LAN", "Steckdose 1-fach SCHUKO 45x45 aluminium", "", "Stk", ""),
                new ProduktKandidat("3", "BRA1201", "Blende CEE-Steckdose aus Aluminium", "", "Stk", "")));
        when(llm.isConfigured()).thenReturn(true);
        when(llm.complete(anyString(), anyString())).thenAnswer(inv -> {
            String user = inv.getArgument(1);
            return user.contains("NRS0005B00") ? "{\"articleNumber\":\"NRS0005B00\"}" : "{\"articleNumber\":\"GS1022LAN\"}";
        });
        assertEquals("2", selector.selectFor(dose, "hw-1").katalogProduktId());
    }

    @Test
    void hauptprodukteNachProduktwort() {
        List<ProduktKandidat> k = List.of(
                new ProduktKandidat("1", "A", "Anschlussblock 5 Steckdosen", "", "Stk", ""),
                new ProduktKandidat("2", "B", "Steckdose 1-fach", "", "Stk", ""));
        assertEquals(List.of("2"), Call2Selector.hauptprodukte("Steckdosen weiss", k).stream().map(ProduktKandidat::id).toList());
        assertEquals(List.of(), Call2Selector.hauptprodukte("FI-Schutzschalter", k));
    }

    @Test
    void mengeWirdAusDerBeschreibungEntfernt() {
        assertEquals("Steckdosen mit Alugehäuse", Call2PromptBuilder.ohneMenge("5 Steckdosen mit Alugehäuse"));
        assertEquals("Steckdosen weiß", Call2PromptBuilder.ohneMenge("drei Steckdosen weiß"));
        assertEquals("Kabelkanal", Call2PromptBuilder.ohneMenge("10 m Kabelkanal").replaceFirst("^m ", ""));
        assertEquals("Einbau", Call2PromptBuilder.ohneMenge("Einbau"));
        assertEquals("(keine)", Call2PromptBuilder.ohneMenge(null));
    }

    @Test
    void zuLangsameAuswahlBehaeltDiePositionOhneKatalogartikel() {
        Position original = new Position("Kabel", null, 3.0, "m");
        java.util.concurrent.CompletableFuture<Position> haengt = new java.util.concurrent.CompletableFuture<>();
        long deadlineVorbei = System.nanoTime() - 1;
        assertEquals(original, Call2Selector.ergebnisOderOriginal(haengt, original, deadlineVorbei));
        assertEquals(true, haengt.isCancelled());
    }

    @Test
    void fertigeAuswahlWirdUebernommen() {
        Position original = new Position("Kabel", null, 3.0, "m");
        Position gewaehlt = original.withKatalogProduktId("42");
        assertEquals(gewaehlt, Call2Selector.ergebnisOderOriginal(
                java.util.concurrent.CompletableFuture.completedFuture(gewaehlt), original, System.nanoTime() + 1_000_000_000L));
    }

    @Test
    void katalognummerWirdNichtGekuerzt() {
        List<ProduktKandidat> k = List.of(
                new ProduktKandidat("1", "AD-1", "Blende", null, "Stk", null),
                new ProduktKandidat("2", "LD01-02AD-1", "Leitungsdose", null, "Stk", null));
        String pick = new Call2AnswerParser(new ObjectMapper()).parsePick("{\"articleNumber\":\"LD01-02AD-1\"}");
        assertEquals("2", Call2Selector.findeKandidat(pick, "", k).id());
    }

    @Test
    void nummerMitTextDrumherumWirdGefunden() {
        List<ProduktKandidat> k = List.of(new ProduktKandidat("7", "MBN116", "LS-Schalter", null, "Stk", null));
        assertEquals("7", Call2Selector.findeKandidat("ART.-NR. MBN116", "", k).id());
        assertEquals(null, Call2Selector.findeKandidat("MBN1160", "", k));
    }
}
