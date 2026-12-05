package de.werkmundo.ai.application;

import de.werkmundo.ai.domain.Position;
import de.werkmundo.ai.domain.ProduktKandidat;

import jakarta.enterprise.context.ApplicationScoped;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Baut System-Prompt und User-Nachricht fuer LLM-Call 2 (Produktauswahl). Das Parsen der
 * Antwort liegt im {@link Call2AnswerParser}.
 *
 * <p>Die Kandidaten werden <b>neutral nach articleNumber sortiert</b>, damit das Modell nicht
 * einfach den ersten Suchtreffer uebernimmt. Preise sind nicht enthalten.
 */
@ApplicationScoped
public class Call2PromptBuilder {

    private final PromptTemplates prompts;

    public Call2PromptBuilder(PromptTemplates prompts) {
        this.prompts = prompts;
    }

    public String systemPrompt() {
        return prompts.call2Produktauswahl();
    }

    /** System-Prompt fuer alternative Katalog-Suchbegriffe, wenn die erste Suche nichts brachte. */
    public String suchbegriffeSystemPrompt() {
        return prompts.call2Suchbegriffe();
    }

    public String suchbegriffeUserContent(Position position) {
        return "POSITION:\n"
                + "  Bezeichnung: " + nz(position.bezeichnung()) + "\n"
                + "  Beschreibung: " + (position.beschreibung() == null || position.beschreibung().isBlank()
                        ? "(keine)" : position.beschreibung()) + "\n\n"
                + "Nenne die alternativen Katalog-Suchbegriffe. Nur JSON.";
    }

    public String userContent(Position position, List<ProduktKandidat> kandidaten) {
        List<ProduktKandidat> neutral = new ArrayList<>(kandidaten);
        neutral.sort(Comparator.comparing(c -> c.articleNumber() == null ? "" : c.articleNumber()));

        StringBuilder sb = new StringBuilder();
        sb.append("POSITION:\n")
                .append("  Bezeichnung: ").append(nz(position.bezeichnung())).append('\n')
                .append("  Beschreibung: ").append(ohneMenge(position.beschreibung())).append('\n')
                // Bewusst ohne Menge: "5 Stk Steckdose" verleitete das LLM zu "Anschlussblock 5 Steckdosen".
                // Fuer die Produktwahl zaehlt nur, WAS geliefert wird, nicht wie viel.
                .append("  Einheit: ").append(nz(position.einheit())).append("\n\n")
                .append("KANDIDATEN (").append(neutral.size()).append("):\n");
        for (ProduktKandidat k : neutral) {
            sb.append("- ").append(nz(k.articleNumber())).append(" | ").append(nz(k.name()))
                    .append(" | ").append(nz(k.description())).append(" | Einheit: ").append(nz(k.unit()))
                    .append('\n');
        }
        sb.append("\nWaehle den passenden articleNumber oder \"")
                .append(Call2AnswerParser.KEIN_TREFFER).append("\". Nur JSON.");
        return sb.toString();
    }

    private static final java.util.regex.Pattern MENGE_VORNE = java.util.regex.Pattern.compile(
            "^(ca\\.?\\s*)?(\\d+([.,]\\d+)?|ein|eine|einen|zwei|drei|vier|fuenf|fünf|sechs|sieben|acht|neun|zehn"
                    + "|elf|zwoelf|zwölf)\\s*(x|mal|stk\\.?|stück|stueck)?\\s+",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    /** Liefermenge vorne in der Beschreibung ("5 Steckdosen mit ...") entfernen: sie ist keine Produkteigenschaft. */
    static String ohneMenge(String beschreibung) {
        if (beschreibung == null || beschreibung.isBlank()) {
            return "(keine)";
        }
        String ohne = MENGE_VORNE.matcher(beschreibung.strip()).replaceFirst("");
        return ohne.isBlank() ? beschreibung.strip() : ohne;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
