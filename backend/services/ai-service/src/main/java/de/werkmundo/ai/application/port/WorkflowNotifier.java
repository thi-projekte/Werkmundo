package de.werkmundo.ai.application.port;

import de.werkmundo.ai.domain.ErgebnisKi;

/** Meldet das KI-Ergebnis an die wartende Prozessinstanz der Process Engine. */
public interface WorkflowNotifier {

    /**
     * Sendet das Ergebnis an die Prozessinstanz mit diesem {@code businessKey}.
     *
     * @throws RuntimeException wenn die Engine das Ergebnis nicht annimmt
     */
    void sendeErgebnis(String businessKey, ErgebnisKi ergebnis);

    /**
     * Meldet, dass keine Positionen ermittelt werden konnten (LLM-Fehler, Timeout). Die
     * Prozessinstanz laeuft dann sofort in den Pfad "Positionsermittlung fehlgeschlagen",
     * statt auf den Timer zu warten.
     *
     * @throws RuntimeException wenn die Engine die Meldung nicht annimmt
     */
    void sendeFehlschlag(String businessKey, String grund);
}
