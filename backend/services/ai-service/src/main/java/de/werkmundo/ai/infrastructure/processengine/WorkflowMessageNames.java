package de.werkmundo.ai.infrastructure.processengine;

/**
 * Message- und Variablennamen, die mit Squad Prozesse (BPMN) abgestimmt sein muessen.
 * Massgeblich ist {@code processengine/bpmn/03_PositionsermittlungFINAL.bpmn}
 * (Receive Task "Angebotspositionen empfangen"), dokumentiert in
 * {@code contracts/workflow/ErgebnisKiMessage.json}.
 */
public final class WorkflowMessageNames {

    /** Name der BPMN-Message am Receive Task "Angebotspositionen empfangen" (Modell 03). */
    public static final String ANGEBOTSPOSITIONEN_MESSAGE = "angebotspositionenEingegangen";

    /** Prozessvariable mit dem KI-Ergebnis (JSON als String), Modell 03 → camunda:out an 02. */
    public static final String ANGEBOTSPOSITIONEN_VARIABLE = "angebotspositionen";

    /** Boolean-Prozessvariable fuer das Gateway "Positionen ermittelt?" (Modell 03). */
    public static final String ERFOLGREICH_VARIABLE = "positionsermittlungErfolgreich";

    /** Alter Name (Sprachschnipselverarbeitung-local.bpmn). Die Variable wird weiter mitgeschickt. */
    public static final String ERGEBNIS_KI_VARIABLE = "ergebnisKI";

    private WorkflowMessageNames() {
    }
}
