package de.werkmundo.ai.domain;

import java.util.List;
import java.util.Objects;

/**
 * Ergebnis der KI-Verarbeitung. Geht als Prozessvariable {@code angebotspositionen} (Message
 * {@code angebotspositionenEingegangen}, korreliert per {@code businessKey}) an die Process Engine.
 *
 * <pre>
 * {
 *   "strukturierteAngebotspositionen": { "leistungen": [...], "material": [...], "notizen": [...] },
 *   "korrekturvorschlaege": ["..."],
 *   "geschaetzteArbeitsdauerStunden": 7,
 *   "arbeitszeiten": [ { "gruppe": "Meister", "stunden": 7 } ]
 * }
 * </pre>
 *
 * <p>{@code geschaetzteArbeitsdauerStunden} ist nur gesetzt, wenn der Handwerker eine Dauer
 * ausgesprochen hat - die KI schaetzt nicht selbst. Stunden sind Aufwand, kein Preis.
 * JSON-Schema: {@code contracts/ai/AiAnalysisResult.json}.
 *
 * @param strukturierteAngebotspositionen erzeugte bzw. korrigierte Positionen
 * @param korrekturvorschlaege            Hinweise/Rueckfragen an den Handwerker
 * @param geschaetzteArbeitsdauerStunden  ausgesprochene Gesamtdauer in Stunden oder {@code null};
 *                                        ohne Angabe die Summe der {@code arbeitszeiten}
 * @param arbeitszeiten                   ausgesprochene Arbeitszeiten je Mitarbeitergruppe
 */
public record ErgebnisKi(
        Angebotspositionen strukturierteAngebotspositionen,
        List<String> korrekturvorschlaege,
        Double geschaetzteArbeitsdauerStunden,
        List<Arbeitszeit> arbeitszeiten
) {

    public ErgebnisKi {
        korrekturvorschlaege = korrekturvorschlaege == null ? List.of() : korrekturvorschlaege.stream().filter(Objects::nonNull).toList();
        arbeitszeiten = arbeitszeiten == null ? List.of() : arbeitszeiten.stream()
                .filter(a -> a != null && a.stunden() != null && a.stunden() > 0)
                .toList();
        if (geschaetzteArbeitsdauerStunden == null && !arbeitszeiten.isEmpty()) {
            geschaetzteArbeitsdauerStunden = arbeitszeiten.stream().mapToDouble(Arbeitszeit::stunden).sum();
        }
    }

    public ErgebnisKi(Angebotspositionen strukturierteAngebotspositionen,
                      List<String> korrekturvorschlaege,
                      Double geschaetzteArbeitsdauerStunden) {
        this(strukturierteAngebotspositionen, korrekturvorschlaege, geschaetzteArbeitsdauerStunden, List.of());
    }

    /** Kopie mit ersetzten Angebotspositionen. */
    public ErgebnisKi withPositionen(Angebotspositionen positionen) {
        return new ErgebnisKi(positionen, korrekturvorschlaege, geschaetzteArbeitsdauerStunden, arbeitszeiten);
    }
}
