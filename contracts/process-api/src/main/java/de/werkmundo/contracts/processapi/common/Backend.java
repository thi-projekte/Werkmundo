package de.werkmundo.contracts.processapi.common;

/**
 * Die Backend-Services, an die die process-api weiterleitet.
 * Der Name wird in Fehlerantworten ({@code backend}) und im Log verwendet.
 */
public enum Backend {
    AI_SERVICE("ai-service"),
    OFFER_SERVICE("offer-service"),
    INVOICE_SERVICE("invoice-service");

    private final String name;

    Backend(String name) {
        this.name = name;
    }

    public String serviceName() {
        return name;
    }
}
