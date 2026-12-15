package de.werkmundo.invoice.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import de.werkmundo.invoice.document.application.port.DocumentPdfGenerator;
import de.werkmundo.invoice.document.application.port.InvoicePdfGenerator;
import de.werkmundo.invoice.document.domain.DocumentSnapshot;
import de.werkmundo.invoice.document.domain.DocumentSnapshot.LineItem;
import de.werkmundo.invoice.document.domain.DocumentSnapshot.Party;
import de.werkmundo.invoice.document.domain.DocumentType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import de.werkmundo.invoice.document.domain.DocumentSnapshot.TaxLine;
import java.math.RoundingMode;

@ApplicationScoped
public class InvoicePdfGeneratorAdapter implements InvoicePdfGenerator {
    private final DocumentPdfGenerator documentPdfGenerator;

    @Inject
    public InvoicePdfGeneratorAdapter(DocumentPdfGenerator documentPdfGenerator) {
        this.documentPdfGenerator = documentPdfGenerator;
    }

    @Override
    public byte[] generate(JsonNode invoiceDraft) {
        return documentPdfGenerator.generate(DocumentType.INVOICE, toSnapshot(invoiceDraft));
    }

    private static DocumentSnapshot toSnapshot(JsonNode invoiceDraft) {
        if (invoiceDraft == null || !invoiceDraft.isObject()) {
            throw new BadRequestException("Invoice draft is required");
        }

        JsonNode customer = invoiceDraft.get("kundendaten");
        if (customer == null || !customer.isObject()) {
            throw new BadRequestException("Invoice customer data is required");
        }

        JsonNode positions = invoiceDraft.get("positions");
        if (positions == null || !positions.isArray() || positions.isEmpty()) {
            throw new BadRequestException("Invoice positions are required");
        }

        BigDecimal netAmount = requiredAmount(invoiceDraft, "gesamtPreis");
        BigDecimal taxRate = new BigDecimal("19");
        BigDecimal taxAmount = netAmount.multiply(taxRate)
                .movePointLeft(2)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal grossAmount = netAmount.add(taxAmount);
        List<LineItem> items = new ArrayList<>();
        for (JsonNode position : positions) {
            if (!position.isObject()) {
                throw new BadRequestException("Invoice position must be an object");
            }
            items.add(new LineItem(
                    requiredText(position, "bezeichnung"),
                    requiredAmount(position, "menge"),
                    optionalText(position, "einheit"),
                    requiredAmount(position, "einzelPreis"),
                    requiredAmount(position, "positionsPreis"), optionalText(position, "type"),
                    position.hasNonNull("discountRate") ? requiredAmount(position, "discountRate") : null));
        }

        JsonNode details = invoiceDraft.get("details");
        String createdAt = details != null && !details.isNull()
                ? requiredText(details, "invoiceDate") : requiredText(invoiceDraft, "createdAt");
        if (createdAt.length() < 10) {
            throw new BadRequestException("Invoice creation date is invalid");
        }
        LocalDate documentDate;
        try {
            documentDate = LocalDate.parse(createdAt.substring(0, 10));
        } catch (DateTimeParseException exception) {
            throw new BadRequestException("Invoice creation date is invalid", exception);
        }

        return new DocumentSnapshot(
                documentDate,
                requiredText(invoiceDraft, "rechnungsnummer"),
                details == null || details.isNull() ? optionalParty(invoiceDraft.get("issuer"))
                        : new Party(optionalText(details, "name"),
                            join(details, "street", "houseNumber", "zipCode", "city"), optionalText(details, "email")),
                new Party(
                        join(customer, "vorname", "nachname"),
                        join(customer, "strasse", "hausnummer", "plz", "ort"),
                        optionalText(customer, "email"),
                        optionalText(customer, "kundennummer")),
                items,
                netAmount,
                List.of(new TaxLine("MwSt. (19 %)", taxRate, taxAmount)),
                grossAmount,
                "EUR",
                details == null || details.isNull() ? optionalText(invoiceDraft, "notes")
                        : "Leistungsdatum: " + optionalText(details, "serviceDate")
                        + (optionalText(details, "taxNumber") == null || optionalText(details, "taxNumber").isBlank()
                            ? "" : " · Steuernummer: " + optionalText(details, "taxNumber"))
                        + (optionalText(details, "vatId") == null || optionalText(details, "vatId").isBlank()
                            ? "" : " · USt-IdNr.: " + optionalText(details, "vatId")),
                null,
                optionalText(invoiceDraft, "projectName"),
                readDiscount(invoiceDraft.get("discount")),
                readCashDiscount(invoiceDraft.get("cashDiscount")));
    }

    private static de.werkmundo.invoice.document.domain.CashDiscount readCashDiscount(JsonNode node) {
        if (node == null || node.isNull()) return null;
        JsonNode days = node.get("days");
        if (days == null || !days.isIntegralNumber() || !days.canConvertToInt()) {
            throw new BadRequestException("Skontofrist muss eine ganze Tageszahl sein.");
        }
        return new de.werkmundo.invoice.document.domain.CashDiscount(requiredAmount(node, "rate"), days.intValue());
    }

    private static de.werkmundo.invoice.domain.Discount readDiscount(JsonNode node) {
        if (node == null || node.isNull()) return null;
        try {
            return new de.werkmundo.invoice.domain.Discount(requiredAmount(node, "rate"),
                    de.werkmundo.invoice.domain.InvoicePositionType.valueOf(requiredText(node, "target")));
        } catch (IllegalArgumentException ex) { throw new BadRequestException("Ungültiger Rabatt.", ex); }
    }

    private static Party optionalParty(JsonNode party) {
        if (party == null || party.isNull()) {
            return null;
        }
        if (!party.isObject()) {
            throw new BadRequestException("Invoice issuer must be an object");
        }
        return new Party(
                optionalText(party, "name"),
                optionalText(party, "address"),
                optionalText(party, "email"));
    }

    private static String join(JsonNode node, String... fields) {
        List<String> values = new ArrayList<>();
        for (String field : fields) {
            String value = optionalText(node, field);
            if (value != null && !value.isBlank()) {
                values.add(value);
            }
        }
        return String.join(" ", values);
    }

    private static String requiredText(JsonNode node, String field) {
        String value = optionalText(node, field);
        if (value == null || value.isBlank()) {
            throw new BadRequestException("Invoice draft requires " + field);
        }
        return value;
    }

    private static String optionalText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new BadRequestException("Invoice field " + field + " must be text");
        }
        return value.textValue();
    }

    private static BigDecimal requiredAmount(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isNumber()) {
            throw new BadRequestException("Invoice field " + field + " must be a number");
        }
        return value.decimalValue();
    }
}
