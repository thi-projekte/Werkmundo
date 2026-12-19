package de.werkmundo.ai.application;

import de.werkmundo.ai.application.port.LlmPort;
import de.werkmundo.ai.domain.AnalyseAuftrag;
import de.werkmundo.ai.domain.ErgebnisKi;

import jakarta.enterprise.context.ApplicationScoped;

import org.jboss.logging.Logger;

/**
 * LLM-Call 1 (Extraktion): Sprachschnipsel bzw. Korrektur → strukturierte Angebotspositionen.
 *
 * <p>Ablauf: Prompt bauen ({@link Call1PromptBuilder}) → LLM aufrufen ({@link LlmPort}) →
 * Antwort parsen ({@link ErgebnisKiParser}). Ohne konfiguriertes LLM oder bei einem Fehler
 * wird das Ergebnis des {@link StubResultGenerator} geliefert (als WARN/ERROR geloggt).
 */
@ApplicationScoped
public class LlmCall1Generator {

    private static final Logger LOG = Logger.getLogger(LlmCall1Generator.class);

    private final LlmPort llm;
    private final Call1PromptBuilder promptBuilder;
    private final ErgebnisKiParser parser;
    private final StubResultGenerator stub;

    public LlmCall1Generator(LlmPort llm,
                             Call1PromptBuilder promptBuilder,
                             ErgebnisKiParser parser,
                             StubResultGenerator stub) {
        this.llm = llm;
        this.promptBuilder = promptBuilder;
        this.parser = parser;
        this.stub = stub;
    }

    /** Mit Stub-Fallback bei LLM-Fehler (Process-Engine-Pfad: der Prozess darf nicht haengen bleiben). */
    public ErgebnisKi generate(AnalyseAuftrag auftrag) {
        return generate(auftrag, true);
    }

    /**
     * @param stubBeiFehler {@code false}: ein LLM-/Parse-Fehler wird als {@link LlmException} geworfen,
     *                      statt das Wallbox-Beispiel zu liefern. Sonst bekaeme der Handwerker ein Angebot,
     *                      das mit seiner Spracheingabe nichts zu tun hat. Ohne Key gibt es weiterhin den Stub.
     */
    public ErgebnisKi generate(AnalyseAuftrag auftrag, boolean stubBeiFehler) {
        if (!llm.isConfigured()) {
            LOG.warnf("Kein LLM konfiguriert (MEGALLM_API_KEY fehlt) - Stub-Fallback (%s, businessKey=%s).",
                    auftrag.typ(), auftrag.businessKey());
            return stub.generate(auftrag.typ());
        }

        try {
            String systemPrompt = promptBuilder.systemPrompt(auftrag.typ());
            String userContent = promptBuilder.userContent(auftrag);
            ErgebnisKi ergebnis;
            try {
                ergebnis = parser.parse(llm.complete(systemPrompt, userContent));
            } catch (UnlesbareAntwortException e) {
                // Das Modell hat geantwortet, aber kein brauchbares JSON geliefert (abgeschnitten,
                // Freitext ...). Ein zweiter Versuch klappt meist; Netzwerk-/Modellfehler werden
                // nicht wiederholt, dort hat der LlmPort schon Retry und Modell-Fallback gemacht.
                LOG.warnf("LLM-Call 1 lieferte keine lesbare Antwort (%s, businessKey=%s) - neuer Versuch.",
                        auftrag.typ(), auftrag.businessKey());
                ergebnis = parser.parse(llm.complete(systemPrompt, userContent));
            }
            LOG.infof("LLM-Call 1 erfolgreich (%s, businessKey=%s).", auftrag.typ(), auftrag.businessKey());
            return ergebnis;
        } catch (RuntimeException e) {
            if (!stubBeiFehler) {
                LOG.errorf("LLM-Call 1 fehlgeschlagen (%s, businessKey=%s): %s",
                        auftrag.typ(), auftrag.businessKey(), e.getMessage());
                throw e instanceof LlmException le ? le : new LlmException("LLM-Call 1 fehlgeschlagen: " + e.getMessage(), e);
            }
            LOG.errorf(e, "LLM-Call 1 fehlgeschlagen - Stub-Fallback (%s, businessKey=%s).",
                    auftrag.typ(), auftrag.businessKey());
            return stub.generate(auftrag.typ());
        }
    }
}
