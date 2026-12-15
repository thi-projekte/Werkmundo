package de.werkmundo.offer.offer;

import de.werkmundo.offer.common.BaseEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

@Entity
@Table(name = "offer")
@JsonInclude(JsonInclude.Include.ALWAYS)
public class Offer extends BaseEntity {

    @Column(unique = true, nullable = false)
    public String businessKey;

    @Column(name = "angebotsnummer", length = 32)
    public String angebotsnummer;

    @Column(name = "offer_title")
    public String title;

    @Column(name = "source_offer_business_key")
    public String sourceOfferBusinessKey;

    @Column(name = "replaced_by_offer_business_key")
    public String replacedByOfferBusinessKey;

    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "customer_access_token_hash")
    public String customerAccessTokenHash;

    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(name = "customer_access_token_expires_at")
    public java.time.Instant customerAccessTokenExpiresAt;

    @com.fasterxml.jackson.annotation.JsonIgnore
    @ElementCollection
    @CollectionTable(name = "offer_customer_requests", joinColumns = @JoinColumn(name = "offer_id"))
    @jakarta.persistence.OrderColumn(name = "request_order")
    @Column(name = "request_text", columnDefinition = "TEXT")
    public List<String> customerChangeRequests = new ArrayList<>();

    @com.fasterxml.jackson.annotation.JsonIgnore
    @jakarta.persistence.Convert(converter = OfferSnapshotConverter.class)
    @Column(name = "offer_snapshot", columnDefinition = "TEXT")
    public OfferSnapshot snapshot;

    // Status Konstanten
    public static final String STATUS_ERFASST = "ERFASST";
    public static final String STATUS_ENTWURF = "ENTWURF";
    public static final String STATUS_IN_BEARBEITUNG = "IN_BEARBEITUNG";
    public static final String STATUS_KI_BEARBEITUNG_ABGESCHLOSSEN = "KI_BEARBEITUNG_ABGESCHLOSSEN";
    public static final String STATUS_KI_FERTIG = "KI_FERTIG";
    public static final String STATUS_VERSANDBEREIT = "VERSANDBEREIT";
    public static final String STATUS_VERSENDET = "VERSENDET";
    public static final String STATUS_ERSETZT = "ERSETZT";
    public static final String STATUS_ANGENOMMEN = "ANGENOMMEN";
    public static final String STATUS_ABGELEHNT = "ABGELEHNT";
    public static final String STATUS_AENDERUNG_GEWUENSCHT = "AENDERUNG_GEWUENSCHT";
    public static final String STATUS_ABGEBROCHEN = "ABGEBROCHEN";
    public static final String STATUS_STORNIERT = "STORNIERT";

    @Column(nullable = false)
    public String status = STATUS_ERFASST;           // Enum-Werte als String: ERFASST, IN_BEARBEITUNG, KI_BEARBEITUNG_ABGESCHLOSSEN, VERSANDBEREIT, VERSENDET, ANGENOMMEN, ABGELEHNT, ABGEBROCHEN, STORNIERT

    @Column(name = "customer_id", nullable = true)
    public String customerId;

    @Column(name = "handwerker_id", nullable = false)
    public String handwerkerId;

    @Column(unique = true)
    public String annahmeToken;     // UUID für öffentlichen Annahme-Link

    @Column(name = "speech_snippet", columnDefinition = "TEXT")
    public String speechSnippet;

    @Column(name = "gesamt_preis", precision = 15, scale = 2)
    public BigDecimal gesamtPreis;

    @Column(name = "discount_rate", precision = 5, scale = 2)
    public BigDecimal discountRate;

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
                    .map(OfferPosition::discountAmount)
                    .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        }
        BigDecimal base = positions.stream().filter(p -> p.type == discountTarget)
                .map(p -> p.positionsPreis).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return discount().amount(base);
    }

    @Column(name = "dispatch_company_email", length = 254)
    public String dispatchCompanyEmail;

    @Column(name = "dispatch_company_phone", length = 40)
    public String dispatchCompanyPhone;

    /**
     * Von der KI geschätzte Gesamt-Arbeitsdauer in Stunden — nur gesetzt, wenn der
     * Handwerker im Sprachschnipsel eine Dauer ausspricht; sonst {@code null}.
     * Dient dem Frontend als Vorbelegung des Arbeitszeit-Felds. Ist der Wert
     * {@code null}, muss der Handwerker die Stunden selbst eintragen.
     */
    @Column(name = "geschaetzte_arbeitsdauer_stunden", precision = 19, scale = 4)
    public BigDecimal geschaetzteArbeitsdauerStunden;

    @OneToMany(mappedBy = "offer", cascade = CascadeType.ALL, orphanRemoval = true)
    public List<OfferPosition> positions = new ArrayList<>();

    /**
     * KI-Korrekturvorschläge zum Angebot. Werden beim KI-/Frontend-Durchlauf
     * gesetzt und persistiert, damit sie auch über die GET-Endpunkte verfügbar sind.
     */
    @ElementCollection
    @CollectionTable(name = "offer_korrekturvorschlaege", joinColumns = @JoinColumn(name = "offer_id"))
    @Column(name = "vorschlag", columnDefinition = "TEXT")
    public List<String> korrekturvorschlaege = new ArrayList<>();

    @OneToMany(mappedBy = "offer", cascade = CascadeType.ALL, orphanRemoval = true)
    public List<OfferStatusHistory> statusHistory = new ArrayList<>();
}
