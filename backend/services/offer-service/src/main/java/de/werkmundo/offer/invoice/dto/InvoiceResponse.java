package de.werkmundo.offer.invoice.dto;

import de.werkmundo.offer.invoice.Invoice;
import de.werkmundo.offer.invoice.InvoicePosition;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Response-DTO für eine Rechnung.
 *
 * <p>Kundendaten werden als strukturiertes JSON-Objekt zurückgegeben
 * (kein roher String), damit das Frontend die Felder direkt auslesen kann.
 */
public class InvoiceResponse {

    public de.werkmundo.offer.invoice.InvoiceDetails details;

    public de.werkmundo.offer.common.Discount discount;
    public BigDecimal discountAmount;
    public de.werkmundo.offer.invoice.CashDiscount cashDiscount;
    public String cashDiscountDeadline;
    public BigDecimal cashDiscountAmount;
    public BigDecimal cashDiscountPayable;
    public Long id;
    public String rechnungsnummer;
    public String offerBusinessKey;
    public String projectName;
    public BigDecimal gesamtPreis;
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;
    public LocalDateTime sentAt;

    /** Kundendaten als strukturiertes JSON-Objekt (Snapshot). */
    public KundendatenSnapshot kundendaten;

    public List<InvoicePosition> positions;

    // -------------------------------------------------------------------------

    /**
     * Snapshot der Kundendaten zum Zeitpunkt der Rechnungserstellung.
     * Kein Join, keine FK – eigene Kopie, im Rechnungsentwurf korrigierbar.
     */
    public static class KundendatenSnapshot {
        public String vorname;
        public String nachname;
        public String email;
        public String strasse;
        public String hausnummer;
        public String plz;
        public String ort;
        public String kundennummer;
    }

    // -------------------------------------------------------------------------

    public static InvoiceResponse fromEntity(Invoice invoice) {
        if (invoice == null) {
            return null;
        }

        InvoiceResponse response = new InvoiceResponse();
        response.details = invoice.details;
        response.discount = invoice.discount();
        response.discountAmount = invoice.discountAmount();
        response.cashDiscount = invoice.cashDiscount();
        if (response.cashDiscount != null && invoice.gesamtPreis != null) {
            response.cashDiscountAmount = response.cashDiscount.amount(invoice.grossAmount());
            response.cashDiscountPayable = invoice.grossAmount().subtract(response.cashDiscountAmount);
            if (invoice.details != null && invoice.details.invoiceDate != null) {
                try {
                    response.cashDiscountDeadline = response.cashDiscount.deadline(
                            java.time.LocalDate.parse(invoice.details.invoiceDate)).toString();
                } catch (java.time.DateTimeException ignored) {
                    // Ein unvollständiger Entwurf bleibt editierbar; finale Prüfung vor Nummerierung.
                }
            }
        }
        response.id = invoice.id;
        response.rechnungsnummer = invoice.rechnungsnummer;
        response.offerBusinessKey = invoice.offerBusinessKey;
        response.projectName = invoice.projectName;
        response.gesamtPreis = invoice.gesamtPreis;
        response.createdAt = invoice.createdAt;
        response.updatedAt = invoice.updatedAt;
        response.sentAt = invoice.sentAt;
        response.positions = invoice.positions != null
                ? new java.util.ArrayList<>(invoice.positions)
                : null;

        KundendatenSnapshot snap = new KundendatenSnapshot();
        snap.vorname = invoice.kundeVorname;
        snap.nachname = invoice.kundeNachname;
        snap.email = invoice.kundeEmail;
        snap.strasse = invoice.kundeStrasse;
        snap.hausnummer = invoice.kundeHausnummer;
        snap.plz = invoice.kundePlz;
        snap.ort = invoice.kundeOrt;
        snap.kundennummer = invoice.kundeKundennummer;
        response.kundendaten = snap;

        return response;
    }
}
