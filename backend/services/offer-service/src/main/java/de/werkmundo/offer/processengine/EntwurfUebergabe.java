package de.werkmundo.offer.processengine;

import de.werkmundo.offer.ai.AiAnalyzeResult;
import jakarta.enterprise.context.ApplicationScoped;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Übergabe des KI-Ergebnisses von der Process Engine an den wartenden Request "Angebot erstellen".
 *
 * <p>Im Prozessmodus ({@code AI_DIRECT_ENABLED=false}) startet {@code POST /offers} die
 * Angebotsabwicklung und wartet, bis die Engine über BPMN 02 "Angebotsentwurf erstellen" das
 * KI-Ergebnis liefert. Das Anlegen des Entwurfs läuft dann im Request des Handwerkers, damit
 * Stundensatz und Katalog mit seinem Token geladen werden. Das Frontend bekommt so wie im
 * Direktmodus sofort einen Entwurf mit Positionen.
 */
@ApplicationScoped
public class EntwurfUebergabe {

    private final Map<String, CompletableFuture<Optional<AiAnalyzeResult>>> wartend = new ConcurrentHashMap<>();

    /** Meldet einen wartenden Request für das Angebot an. */
    public CompletableFuture<Optional<AiAnalyzeResult>> anmelden(String businessKey) {
        CompletableFuture<Optional<AiAnalyzeResult>> ergebnis = new CompletableFuture<>();
        wartend.put(businessKey, ergebnis);
        return ergebnis;
    }

    /** Request wartet nicht mehr (Zeitüberschreitung oder Fehler). */
    public void abmelden(String businessKey) {
        wartend.remove(businessKey);
    }

    /**
     * Übergibt das KI-Ergebnis ({@code null} = leerer Entwurf).
     *
     * @return {@code true}, wenn ein wartender Request den Entwurf anlegt
     */
    public boolean uebergeben(String businessKey, AiAnalyzeResult kiErgebnis) {
        CompletableFuture<Optional<AiAnalyzeResult>> ergebnis = wartend.remove(businessKey);
        return ergebnis != null && ergebnis.complete(Optional.ofNullable(kiErgebnis));
    }
}
