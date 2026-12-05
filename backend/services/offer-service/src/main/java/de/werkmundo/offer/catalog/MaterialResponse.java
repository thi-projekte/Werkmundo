package de.werkmundo.offer.catalog;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Antwortobjekt für die Materialabfrage des Catalog-Service.
 *
 * <p>Entspricht dem {@code MaterialResponse} des catalog-service.
 */
public class MaterialResponse {
    public UUID id;
    public String articleNumber;
    public String name;
    public String description;
    public String manufacturer;
    public BigDecimal price;
    public String unit;
    public String currency;
    /** NET oder GROSS (Bruttopreise z. B. aus der Hager-Testdatei). */
    public String priceBasis;
    public BigDecimal taxRate;

    /**
     * Nettoeinzelpreis in Euro wie bei der Katalogauswahl im Frontend: NET unveraendert,
     * GROSS durch (1 + Steuersatz) geteilt (Standard 19 %). Sonst (keine EUR, unbekannte Basis) leer.
     */
    public java.util.Optional<BigDecimal> netPriceEur() {
        if (price == null || !"EUR".equals(currency)) {
            return java.util.Optional.empty();
        }
        if ("NET".equals(priceBasis)) {
            return java.util.Optional.of(price);
        }
        if ("GROSS".equals(priceBasis)) {
            BigDecimal rate = taxRate != null ? taxRate : BigDecimal.valueOf(19);
            BigDecimal factor = BigDecimal.ONE.add(rate.movePointLeft(2));
            return java.util.Optional.of(price.divide(factor, 2, java.math.RoundingMode.HALF_UP));
        }
        return java.util.Optional.empty();
    }
}
