package de.werkmundo.offer.invoice;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.werkmundo.offer.common.BaseEntity;
import de.werkmundo.offer.common.OfferPositionType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.math.BigDecimal;

/**
 * Entität für eine Rechnungsposition.
 *
 * <p>Wird bei der Rechnungserstellung aus den OfferPosition-Einträgen des
 * zugehörigen Angebots kopiert. Jede Rechnungsposition ist eine eigenständige
 * Kopie und nicht mit der ursprünglichen OfferPosition verknüpft.
 */
@Entity
@Table(name = "invoice_position")
@JsonInclude(JsonInclude.Include.ALWAYS)
public class InvoicePosition extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invoice_id", nullable = false)
    @JsonIgnore
    public Invoice invoice;

    public String hersteller;
    public String bezeichnung;
    @Column(precision = 38, scale = 4)
    public BigDecimal menge;
    public String einheit;

    /** Referenz auf catalog-service, keine Datenbank-FK. */
    public String katalogProduktId;

    @Column(precision = 15, scale = 2)
    public BigDecimal einzelPreis;

    @Column(precision = 15, scale = 2)
    public BigDecimal positionsPreis;

    @jakarta.persistence.Column(name = "discount_rate", precision = 5, scale = 2)
    public BigDecimal discountRate;

    public BigDecimal discountAmount() {
        return discountRate == null || positionsPreis == null
                ? BigDecimal.ZERO.setScale(2)
                : positionsPreis.multiply(discountRate).movePointLeft(2)
                        .setScale(2, java.math.RoundingMode.HALF_UP);
    }

    public Integer reihenfolge;

    @Enumerated(EnumType.STRING)
    public OfferPositionType type;
}
