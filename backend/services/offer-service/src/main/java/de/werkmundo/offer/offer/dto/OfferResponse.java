    package de.werkmundo.offer.offer.dto;

import de.werkmundo.offer.offer.Offer;
import de.werkmundo.offer.offer.OfferPosition;
import de.werkmundo.offer.offer.OfferStatusHistory;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Response-DTO representing an Offer sent to the frontend.
 */
public class OfferResponse {
    public static final String EXTERNAL_RELEASE_NOTE = "Für externen Versand freigegeben";
    public de.werkmundo.offer.common.Discount discount;
    public BigDecimal discountAmount;
    public Long id;
    public String businessKey;
    public String offerNumber;
    public String status;
    public String customerId;
    public de.werkmundo.offer.offer.OfferSnapshot.Customer kundendaten;
    public String title;
    public String sourceOfferBusinessKey;
    public String replacedByOfferBusinessKey;
    public String handwerkerId;
    public String speechSnippet;
    public List<OfferPosition> positions;
    public List<OfferStatusHistory> statusHistory;
    public List<String> korrekturvorschlaege;
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;
    public BigDecimal gesamtPreis;
    /** Von der KI geschätzte Arbeitsdauer in Stunden; {@code null}, wenn nicht ausgesprochen. */
    public BigDecimal geschaetzteArbeitsdauerStunden;
    public String annahmeToken;
    public String snapshotReference;
    public boolean releasedForExternalSharing;
    public String dispatchCompanyEmail;
    public String dispatchCompanyPhone;

    public static OfferResponse fromEntity(Offer offer) {
        if (offer == null) {
            return null;
        }
        OfferResponse response = new OfferResponse();
        response.id = offer.id;
        response.businessKey = offer.businessKey;
        response.offerNumber = offer.angebotsnummer;
        response.status = offer.status;
        response.customerId = offer.customerId;
        response.title = offer.title;
        response.sourceOfferBusinessKey = offer.sourceOfferBusinessKey;
        response.replacedByOfferBusinessKey = offer.replacedByOfferBusinessKey;
        response.handwerkerId = offer.handwerkerId;
        response.annahmeToken = offer.annahmeToken;
        response.snapshotReference = offer.snapshot == null ? null : offer.snapshot.reference();
        response.speechSnippet = offer.speechSnippet;
        response.positions = offer.positions != null ? new java.util.ArrayList<>(offer.positions) : null;
        if (offer.snapshot != null && !Offer.STATUS_ENTWURF.equals(offer.status)) {
            response.customerId = offer.snapshot.customerId();
            response.kundendaten = offer.snapshot.kundendaten();
            response.positions = offer.snapshot.toPositions();
        }
        response.statusHistory = offer.statusHistory != null ? new java.util.ArrayList<>(offer.statusHistory) : null;
        response.releasedForExternalSharing = response.statusHistory != null
                && response.statusHistory.stream().anyMatch(history -> EXTERNAL_RELEASE_NOTE.equals(history.notiz));
        response.korrekturvorschlaege = offer.korrekturvorschlaege != null ? new java.util.ArrayList<>(offer.korrekturvorschlaege) : null;
        response.createdAt = offer.createdAt;
        response.updatedAt = offer.updatedAt;
        response.gesamtPreis = offer.snapshot == null || Offer.STATUS_ENTWURF.equals(offer.status) ? offer.gesamtPreis
                : offer.snapshot.positions().stream().map(p -> p.positionsPreis())
                        .filter(java.util.Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        response.discount = offer.snapshot != null && !Offer.STATUS_ENTWURF.equals(offer.status) ? offer.snapshot.discount() : offer.discount();
        response.discountAmount = offer.snapshot != null && !Offer.STATUS_ENTWURF.equals(offer.status) ? offer.snapshot.discountAmount() : offer.discountAmount();
        if (offer.snapshot != null && !Offer.STATUS_ENTWURF.equals(offer.status)) response.gesamtPreis = response.gesamtPreis.subtract(response.discountAmount);
        response.geschaetzteArbeitsdauerStunden = offer.geschaetzteArbeitsdauerStunden;
        response.dispatchCompanyEmail = offer.dispatchCompanyEmail;
        response.dispatchCompanyPhone = offer.dispatchCompanyPhone;
        return response;
    }
}
