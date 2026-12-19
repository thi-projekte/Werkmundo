package de.werkmundo.offer.invoice;

import de.werkmundo.offer.common.BaseEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.time.LocalDateTime;
import jakarta.persistence.OrderBy;

/**
 * Entität für eine Rechnung.
 *
 * <p>Rechnungen leben in derselben Datenbank wie Angebote (offer-db) und haben einen
 * eigenen Nummernkreis sowie Lifecycle. Die Verbindung zum Angebot ist eine logische
 * Referenz (offerId), keine Datenbank-Fremdschlüssel-Beziehung über Service-Grenzen.
 *
 * <p>Kundendaten werden als Snapshot gespeichert (kein Join), damit die Rechnung
 * unabhängig von zukünftigen Änderungen am Kundenprofil korrekt bleibt.
 */
@Entity
@Table(name = "invoice")
public class Invoice extends BaseEntity {

    /**
     * Eindeutige Rechnungsnummer im Format RE-{Jahr}-{NNN}.
     * UNIQUE-Constraint auf Datenbankebene sichert Einzigartigkeit ab.
     */
    @Column(name = "rechnungsnummer", unique = true)
    public String rechnungsnummer;

    @Column(name = "sent_at")
    public LocalDateTime sentAt;

    @Column(name = "offer_business_key", nullable = false, unique = true)
    public String offerBusinessKey;

    @Column(name = "project_name", length = 255)
    public String projectName;

    // -----------------------------------------------------------------------
    // Kundendaten-Snapshot (Kopie zum Zeitpunkt der Rechnungserstellung)
    // -----------------------------------------------------------------------

    @Column(name = "kunde_vorname")
    public String kundeVorname;

    @Column(name = "kunde_nachname")
    public String kundeNachname;

    @Column(name = "kunde_email")
    public String kundeEmail;

    @Column(name = "kunde_strasse")
    public String kundeStrasse;

    @Column(name = "kunde_hausnummer")
    public String kundeHausnummer;

    @Column(name = "kunde_plz")
    public String kundePlz;

    @Column(name = "kunde_ort")
    public String kundeOrt;

    @Column(name = "kunde_kundennummer")
    public String kundeKundennummer;

    @jakarta.persistence.Embedded
    public InvoiceDetails details;

    // -----------------------------------------------------------------------

    @Column(name = "gesamt_preis", precision = 15, scale = 2)
    public BigDecimal gesamtPreis;

    @Column(name = "discount_rate", precision = 5, scale = 2)
    public BigDecimal discountRate;

    @Column(name = "cash_discount_rate", precision = 5, scale = 2)
    public BigDecimal cashDiscountRate;

    @Column(name = "cash_discount_days")
    public Integer cashDiscountDays;

    public CashDiscount cashDiscount() {
        return cashDiscountRate == null ? null : new CashDiscount(cashDiscountRate, cashDiscountDays);
    }

    public void setCashDiscount(CashDiscount cashDiscount) {
        cashDiscountRate = cashDiscount == null ? null : cashDiscount.rate();
        cashDiscountDays = cashDiscount == null ? null : cashDiscount.days();
    }

    public BigDecimal grossAmount() {
        return gesamtPreis.add(gesamtPreis.multiply(new BigDecimal("0.19")).setScale(2, java.math.RoundingMode.HALF_UP));
    }

    @jakarta.persistence.Enumerated(jakarta.persistence.EnumType.STRING)
    @Column(name = "discount_target")
    public de.werkmundo.offer.common.OfferPositionType discountTarget;

    public de.werkmundo.offer.common.Discount discount() {
        return discountRate == null ? null : new de.werkmundo.offer.common.Discount(discountRate, discountTarget);
    }

    public void setDiscount(de.werkmundo.offer.common.Discount discount) {
        discountRate = discount == null ? null : discount.rate();
        discountTarget = discount == null ? null : discount.target();
    }

    public BigDecimal discountAmount() {
        if (discountRate == null) {
            return positions.stream()
                    .map(InvoicePosition::discountAmount)
                    .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        }
        BigDecimal base = positions.stream().filter(p -> p.type == discountTarget)
                .map(p -> p.positionsPreis).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return discount().amount(base);
    }

    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("reihenfolge ASC, id ASC")
    public List<InvoicePosition> positions = new ArrayList<>();
}
