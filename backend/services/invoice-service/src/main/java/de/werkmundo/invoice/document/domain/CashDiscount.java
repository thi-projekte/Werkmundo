package de.werkmundo.invoice.document.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import jakarta.ws.rs.BadRequestException;

/** Unveränderliche Skontobedingung des Dokumentstandes. */
public record CashDiscount(BigDecimal rate, Integer days) {
    public CashDiscount {
        if (rate == null || rate.signum() <= 0 || rate.compareTo(new BigDecimal("100")) > 0
                || rate.stripTrailingZeros().scale() > 2 || days == null || days < 1) {
            throw new BadRequestException("Ungültiger Skontosatz oder ungültige Skontofrist.");
        }
    }
    public BigDecimal amount(BigDecimal gross) {
        return gross.multiply(rate).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
    }
    public LocalDate deadline(LocalDate invoiceDate) {
        LocalDate result = invoiceDate.plusDays(days);
        if (result.getYear() > 9999) throw new java.time.DateTimeException("Skontodatum außerhalb des darstellbaren Bereichs.");
        return result;
    }
}
