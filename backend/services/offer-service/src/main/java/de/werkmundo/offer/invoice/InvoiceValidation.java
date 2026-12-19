package de.werkmundo.offer.invoice;

import de.werkmundo.offer.invoice.dto.InvoiceResponse;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

/** Prüfung des gespeicherten Standardfalls EUR mit 19 % Umsatzsteuer. */
final class InvoiceValidation {
    private static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999999999.99");

    private InvoiceValidation() {}

    static void validate(Invoice invoice) {
        Map<String, String> errors = new LinkedHashMap<>();
        InvoiceDetails d = invoice.details == null ? new InvoiceDetails() : invoice.details;
        required(errors, "details.name", d.name);
        required(errors, "details.street", d.street);
        required(errors, "details.houseNumber", d.houseNumber);
        required(errors, "details.zipCode", d.zipCode);
        required(errors, "details.city", d.city);
        date(errors, "details.invoiceDate", d.invoiceDate);
        date(errors, "details.serviceDate", d.serviceDate);
        if (blank(d.taxNumber) && blank(d.vatId)) {
            errors.put("details.taxNumber", "Steuernummer oder USt-IdNr. angeben.");
            errors.put("details.vatId", "Steuernummer oder USt-IdNr. angeben.");
        }
        if (!blank(d.taxNumber)) {
            String digits = d.taxNumber.replaceAll("[ /]", "");
            if (!digits.matches("(?:[0-9]{10}|[0-9]{11}|[0-9]{13})"))
                errors.put("details.taxNumber", "Steuernummer mit 10, 11 oder 13 Ziffern angeben.");
        }
        if (!blank(d.vatId) && !d.vatId.matches("DE[0-9]{9}"))
            errors.put("details.vatId", "USt-IdNr. im Format DE und 9 Ziffern angeben.");
        if (blank(invoice.kundeVorname) && blank(invoice.kundeNachname))
            errors.put("kundendaten.nachname", "Name des Rechnungsempfängers angeben.");
        required(errors, "kundendaten.strasse", invoice.kundeStrasse);
        required(errors, "kundendaten.hausnummer", invoice.kundeHausnummer);
        required(errors, "kundendaten.plz", invoice.kundePlz);
        required(errors, "kundendaten.ort", invoice.kundeOrt);
        if (blank(invoice.kundeEmail) || !invoice.kundeEmail.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))
            errors.put("kundendaten.email", "Gültige E-Mail-Adresse für den Versand angeben.");
        if (invoice.positions.isEmpty()) errors.put("positions", "Mindestens eine Position angeben.");
        BigDecimal sum = BigDecimal.ZERO;
        for (int i = 0; i < invoice.positions.size(); i++) {
            InvoicePosition p = invoice.positions.get(i);
            String key = "positions[" + i + "].";
            required(errors, key + "bezeichnung", p.bezeichnung);
            required(errors, key + "einheit", p.einheit);
            if (p.menge == null || p.menge.signum() <= 0)
                errors.put(key + "menge", "Menge muss größer als 0 sein.");
            if (p.einzelPreis == null || p.einzelPreis.signum() < 0)
                errors.put(key + "einzelPreis", "Nicht negativen Einzelpreis angeben.");
            if (p.menge != null && p.einzelPreis != null) {
                BigDecimal expected = p.menge.multiply(p.einzelPreis).setScale(2, RoundingMode.HALF_UP);
                if (p.positionsPreis == null || expected.compareTo(p.positionsPreis) != 0)
                    errors.put(key + "einzelPreis", "Positionsbetrag stimmt nicht mit Menge und Einzelpreis überein.");
                sum = sum.add(expected);
            }
        }
        sum = sum.subtract(invoice.discountAmount());
        if (invoice.gesamtPreis == null || sum.compareTo(invoice.gesamtPreis) != 0
                || sum.signum() < 0 || sum.compareTo(MAX_AMOUNT) > 0)
            errors.put("gesamtPreis", "Gespeicherter Nettobetrag ist ungültig.");
        if (invoice.cashDiscount() != null && invoice.details != null && invoice.details.invoiceDate != null) {
            try {
                invoice.cashDiscount().deadline(java.time.LocalDate.parse(invoice.details.invoiceDate));
            } catch (java.time.DateTimeException ex) {
                errors.put("cashDiscount.days", "Rechnungsdatum und Skontofrist ergeben kein gültiges Skontodatum.");
            }
        }
        // Steuer- und Bruttobetrag werden ausschließlich aus dem geprüften Nettobetrag berechnet.
        if (!errors.isEmpty()) fail(errors, invoice);
    }

    static void checkStorage(Invoice invoice) {
        Map<String, String> errors = new LinkedHashMap<>();
        InvoiceDetails d = invoice.details == null ? new InvoiceDetails() : invoice.details;
        String[] keys = {"details.invoiceDate", "details.serviceDate", "details.name", "details.street",
                "details.houseNumber", "details.zipCode", "details.city", "details.email", "details.taxNumber",
                "details.vatId", "kundendaten.vorname", "kundendaten.nachname", "kundendaten.email",
                "kundendaten.strasse", "kundendaten.hausnummer", "kundendaten.plz", "kundendaten.ort"};
        String[] values = {d.invoiceDate, d.serviceDate, d.name, d.street, d.houseNumber, d.zipCode,
                d.city, d.email, d.taxNumber, d.vatId, invoice.kundeVorname, invoice.kundeNachname,
                invoice.kundeEmail, invoice.kundeStrasse, invoice.kundeHausnummer, invoice.kundePlz, invoice.kundeOrt};
        for (int i = 0; i < keys.length; i++) checkLength(errors, keys[i], values[i]);
        for (int i = 0; i < invoice.positions.size(); i++) {
            checkLength(errors, "positions[" + i + "].bezeichnung", invoice.positions.get(i).bezeichnung);
            checkLength(errors, "positions[" + i + "].einheit", invoice.positions.get(i).einheit);
        }
        if (invoice.gesamtPreis.abs().compareTo(MAX_AMOUNT) > 0)
            errors.put("gesamtPreis", "Nettobetrag ist zu groß.");
        if (!errors.isEmpty()) fail(errors, null);
    }

    private static void checkLength(Map<String, String> errors, String field, String value) {
        if (value != null && value.length() > 255) errors.put(field, "Höchstens 255 Zeichen angeben.");
    }

    static void checkPrecision(InvoiceService.PositionInput input, int index) {
        Map<String, String> errors = new LinkedHashMap<>();
        String key = "positions[" + index + "].";
        if (input.menge() != null && (input.menge().stripTrailingZeros().scale() > 4
                || input.menge().precision() - input.menge().scale() > 34))
            errors.put(key + "menge", "Höchstens 4 Nachkommastellen und 34 Vorkommastellen angeben.");
        if (input.einzelPreis() != null && (input.einzelPreis().stripTrailingZeros().scale() > 2
                || input.einzelPreis().abs().compareTo(MAX_AMOUNT) > 0))
            errors.put(key + "einzelPreis", "Einzelpreis überschreitet die erlaubte Genauigkeit oder Größe.");
        if (input.menge() != null && input.einzelPreis() != null
                && input.menge().multiply(input.einzelPreis()).abs().compareTo(MAX_AMOUNT) > 0)
            errors.put(key + "einzelPreis", "Positionsbetrag ist zu groß.");
        if (!errors.isEmpty()) fail(errors, null);
    }

    private static void date(Map<String, String> errors, String field, String value) {
        try {
            if (value == null || !value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}"))
                throw new DateTimeParseException("Datum fehlt", "", 0);
            LocalDate.parse(value);
        } catch (DateTimeParseException exception) {
            errors.put(field, "Gültiges Datum angeben.");
        }
    }

    private static void required(Map<String, String> errors, String field, String value) {
        if (blank(value)) errors.put(field, "Pflichtangabe fehlt.");
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }

    private static void fail(Map<String, String> errors, Invoice invoice) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", "Rechnungsangaben prüfen und die markierten Felder korrigieren.");
        body.put("fieldErrors", errors);
        if (invoice != null) body.put("invoice", InvoiceResponse.fromEntity(invoice));
        throw new WebApplicationException(Response.status(422).type(MediaType.APPLICATION_JSON).entity(body).build());
    }
}
