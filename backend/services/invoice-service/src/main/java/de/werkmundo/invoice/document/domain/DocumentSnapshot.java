package de.werkmundo.invoice.document.domain;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

public record DocumentSnapshot(
        LocalDate documentDate,
        String invoiceNumber,
        Party issuer,
        Party customer,
        List<LineItem> items,
        BigDecimal netAmount,
        List<TaxLine> taxLines,
        BigDecimal totalAmount,
        String currency,
        String notes,
        String referenceNumber,
        String projectName,
        de.werkmundo.invoice.domain.Discount discount,
        CashDiscount cashDiscount) {

    public DocumentSnapshot(LocalDate documentDate, String invoiceNumber, Party issuer, Party customer,
            List<LineItem> items, BigDecimal netAmount, List<TaxLine> taxLines, BigDecimal totalAmount,
            String currency, String notes, String referenceNumber) {
        this(documentDate, invoiceNumber, issuer, customer, items, netAmount, taxLines, totalAmount,
                currency, notes, referenceNumber, null, null, null);
    }

    public DocumentSnapshot(LocalDate documentDate, String invoiceNumber, Party issuer, Party customer,
            List<LineItem> items, BigDecimal netAmount, List<TaxLine> taxLines, BigDecimal totalAmount,
            String currency, String notes, String referenceNumber, String projectName) {
        this(documentDate, invoiceNumber, issuer, customer, items, netAmount, taxLines, totalAmount,
                currency, notes, referenceNumber, projectName, null, null);
    }

    public DocumentSnapshot(LocalDate documentDate, String invoiceNumber, Party issuer, Party customer,
            List<LineItem> items, BigDecimal netAmount, List<TaxLine> taxLines, BigDecimal totalAmount,
            String currency, String notes, String referenceNumber, de.werkmundo.invoice.domain.Discount discount) {
        this(documentDate, invoiceNumber, issuer, customer, items, netAmount, taxLines, totalAmount,
                currency, notes, referenceNumber, null, discount, null);
    }

    public String cashDiscountCondition() {
        return "Bei Zahlung bis " + cashDiscount.deadline(documentDate).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                + " (" + cashDiscount.days() + " Tage ab Rechnungsdatum) "
                + cashDiscount.rate().stripTrailingZeros().toPlainString() + "% Skonto: Zahlbetrag "
                + java.text.NumberFormat.getCurrencyInstance(java.util.Locale.GERMANY)
                        .format(totalAmount.subtract(cashDiscount.amount(totalAmount))) + ".";
    }

    public BigDecimal discountAmount() {
        return discount == null ? BigDecimal.ZERO.setScale(2) : discount.amount(items.stream()
                .filter(p -> discount.target().name().equals(p.type())).map(LineItem::lineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    public String discountLabel() {
        return "Rabatt " + discount.rate().stripTrailingZeros().toPlainString() + "% auf "
                + (discount.target() == de.werkmundo.invoice.domain.InvoicePositionType.MATERIAL ? "Material" : "Arbeitszeit");
    }

    public DocumentSnapshot {
        Objects.requireNonNull(documentDate, "documentDate");
        Objects.requireNonNull(customer, "customer");
        items = List.copyOf(items);
        Objects.requireNonNull(netAmount, "netAmount");
        taxLines = List.copyOf(taxLines);
        Objects.requireNonNull(totalAmount, "totalAmount");
        Objects.requireNonNull(currency, "currency");
        if (cashDiscount != null) {
            try { cashDiscount.deadline(documentDate); }
            catch (java.time.DateTimeException ex) { throw new jakarta.ws.rs.BadRequestException("Ungültiges Skontodatum.", ex); }
        }
        if (discount != null) {
            if (items.stream().noneMatch(p -> discount.target().name().equals(p.type()))) {
                throw new jakarta.ws.rs.BadRequestException("Keine Position für die Rabattkategorie vorhanden.");
            }
            BigDecimal base = items.stream().filter(p -> discount.target().name().equals(p.type()))
                    .map(LineItem::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
            netAmount = items.stream().map(LineItem::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add)
                    .subtract(discount.amount(base));
            if (taxLines.size() != 1 || taxLines.get(0).rate() == null) {
                throw new jakarta.ws.rs.BadRequestException("Rabatt benötigt einen einheitlichen Steuersatz.");
            }
            var tax = taxLines.get(0);
            BigDecimal taxAmount = netAmount.multiply(tax.rate()).movePointLeft(2)
                    .setScale(2, java.math.RoundingMode.HALF_UP);
            taxLines = List.of(new TaxLine(tax.label(), tax.rate(), taxAmount));
            totalAmount = netAmount.add(taxAmount);
        }
    }

    public record Party(String name, String address, String email, String customerNumber) {
        public Party(String name, String address, String email) {
            this(name, address, email, null);
        }
    }

    public record LineItem(
            String description,
            BigDecimal quantity,
            String unit,
            BigDecimal unitPrice,
            BigDecimal lineTotal,
            String type,
            BigDecimal discountRate) {
        public LineItem(String description, BigDecimal quantity, String unit,
                BigDecimal unitPrice, BigDecimal lineTotal) {
            this(description, quantity, unit, unitPrice, lineTotal, null, null);
        }

        public LineItem(String description, BigDecimal quantity, String unit,
                BigDecimal unitPrice, BigDecimal lineTotal, String type) {
            this(description, quantity, unit, unitPrice, lineTotal, type, null);
        }

        public BigDecimal positionDiscountAmount() {
            return discountRate == null ? BigDecimal.ZERO
                    : lineTotal.multiply(discountRate).movePointLeft(2)
                            .setScale(2, java.math.RoundingMode.HALF_UP);
        }
    }

    public record TaxLine(String label, BigDecimal rate, BigDecimal amount) {
    }
}
