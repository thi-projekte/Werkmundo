package de.werkmundo.offer.invoice;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import jakarta.ws.rs.BadRequestException;

/** Bedingter Nachlass auf den Bruttobetrag bei Zahlung innerhalb der Frist. */
public record CashDiscount(BigDecimal rate, Integer days) {
    public CashDiscount {
        if (rate == null || rate.signum() <= 0 || rate.compareTo(new BigDecimal("100")) > 0
                || rate.stripTrailingZeros().scale() > 2 || days == null || days < 1) {
            throw new BadRequestException("Skonto benötigt einen Satz über 0 bis 100 % mit höchstens zwei Nachkommastellen und eine positive ganze Tagesfrist.");
        }
    }

    @com.fasterxml.jackson.annotation.JsonCreator
    public static CashDiscount fromJson(@com.fasterxml.jackson.annotation.JsonProperty("rate") BigDecimal rate,
            @com.fasterxml.jackson.annotation.JsonProperty("days") BigDecimal days) {
        try { return new CashDiscount(rate, days == null ? null : days.intValueExact()); }
        catch (ArithmeticException ex) { throw new BadRequestException("Skontofrist muss eine ganze Tageszahl sein.", ex); }
    }

    public BigDecimal amount(BigDecimal gross) {
        return gross.multiply(rate).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
    }

    public LocalDate deadline(LocalDate invoiceDate) {
        LocalDate result = invoiceDate.plusDays(days);
        if (result.getYear() > 9999) throw new java.time.DateTimeException("Skontodatum liegt außerhalb des darstellbaren Datumsbereichs.");
        return result;
    }
}
