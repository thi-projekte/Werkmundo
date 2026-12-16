package de.werkmundo.offer.offer;

import de.werkmundo.offer.common.BaseEntity;
import de.werkmundo.offer.common.OfferPositionType;
import jakarta.persistence.*;
import java.math.BigDecimal;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;

@Entity
@Table(name = "offer_position")
@JsonInclude(JsonInclude.Include.ALWAYS)
public class OfferPosition extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "offer_id", nullable = false)
    @JsonIgnore // Prevent infinite recursion during JSON serialization
    public Offer offer;

    public String hersteller;
    public String bezeichnung;
    public String beschreibung;
    @Column(precision = 38, scale = 4)
    public BigDecimal menge;
    public String einheit;
    public String katalogProduktId;   // Referenz auf catalog-service, keine FK
    @Column(precision = 15, scale = 2)
    public BigDecimal einzelPreis;

    @Column(precision = 15, scale = 2)
    public BigDecimal positionsPreis;

    @Column(name = "discount_rate", precision = 5, scale = 2)
    public BigDecimal discountRate;

    public BigDecimal discountAmount() {
        return calculateDiscount(positionsPreis, discountRate);
    }

    static BigDecimal calculateDiscount(BigDecimal lineTotal, BigDecimal rate) {
        if (lineTotal == null || rate == null) {
            return BigDecimal.ZERO.setScale(2);
        }
        return lineTotal.multiply(rate).movePointLeft(2)
                .setScale(2, java.math.RoundingMode.HALF_UP);
    }
    public Integer reihenfolge;

    @Enumerated(EnumType.STRING)
    public OfferPositionType type;
}
