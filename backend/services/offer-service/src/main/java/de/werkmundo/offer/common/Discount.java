package de.werkmundo.offer.common;

import java.math.BigDecimal;
import java.math.RoundingMode;
import jakarta.ws.rs.BadRequestException;

/** Ein prozentualer Nachlass auf genau eine Positionskategorie. */
public record Discount(BigDecimal rate, OfferPositionType target) {
    public Discount {
        if (rate == null || rate.signum() <= 0 || rate.compareTo(new BigDecimal("100")) > 0
                || rate.stripTrailingZeros().scale() > 2
                || (target != OfferPositionType.MATERIAL && target != OfferPositionType.ARBEITSZEIT)) {
            throw new BadRequestException("Rabatt: 0 < Satz <= 100 mit höchstens zwei Nachkommastellen; Ziel Material oder Arbeitszeit.");
        }
    }

    public BigDecimal amount(BigDecimal eligibleNet) {
        return eligibleNet.multiply(rate).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
    }
}
