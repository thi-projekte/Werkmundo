package de.werkmundo.invoice.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import jakarta.ws.rs.BadRequestException;

public record Discount(BigDecimal rate, InvoicePositionType target) {
    public Discount {
        if (rate == null || rate.signum() <= 0 || rate.compareTo(new BigDecimal("100")) > 0
                || rate.stripTrailingZeros().scale() > 2
                || (target != InvoicePositionType.MATERIAL && target != InvoicePositionType.ARBEITSZEIT)) {
            throw new BadRequestException("Ungültiger Kategorienrabatt.");
        }
    }
    public BigDecimal amount(BigDecimal eligibleNet) {
        return eligibleNet.multiply(rate).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
    }
}
