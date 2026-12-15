package de.werkmundo.offer.offer;

import de.werkmundo.offer.common.OfferPositionType;
import de.werkmundo.offer.user.CustomerDTO;
import java.math.BigDecimal;
import java.util.List;

/** Der beim Versand festgehaltene Datenstand dieses businessKey. */
public record OfferSnapshot(String reference, String customerId, Customer kundendaten, List<Position> positions, de.werkmundo.offer.common.Discount discount) {
    public OfferSnapshot {
        positions = List.copyOf(positions);
    }

    public OfferSnapshot(String reference, String customerId, Customer kundendaten, List<Position> positions) {
        this(reference, customerId, kundendaten, positions, null);
    }

    public BigDecimal discountAmount() {
        if (discount == null) {
            return positions.stream()
                    .map(position -> OfferPosition.calculateDiscount(
                            position.positionsPreis(), position.discountRate()))
                    .reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
        }
        return discount.amount(positions.stream()
                .filter(position -> position.type() == discount.target())
                .map(Position::positionsPreis)
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    public record Customer(String vorname, String nachname, String email, String strasse,
                           String hausnummer, String plz, String ort, String kundennummer) {
        public Customer(String vorname, String nachname, String email, String strasse,
                        String hausnummer, String plz, String ort) {
            this(vorname, nachname, email, strasse, hausnummer, plz, ort, null);
        }
    }

    public record Position(Long id, String hersteller, String bezeichnung, String beschreibung,
                           BigDecimal menge, String einheit, String katalogProduktId,
                           BigDecimal einzelPreis, BigDecimal positionsPreis, Integer reihenfolge,
                           OfferPositionType type, BigDecimal discountRate) {
        public Position(Long id, String hersteller, String bezeichnung, String beschreibung,
                        BigDecimal menge, String einheit, String katalogProduktId,
                        BigDecimal einzelPreis, BigDecimal positionsPreis, Integer reihenfolge,
                        OfferPositionType type) {
            this(id, hersteller, bezeichnung, beschreibung, menge, einheit, katalogProduktId,
                    einzelPreis, positionsPreis, reihenfolge, type, null);
        }
    }

    public static OfferSnapshot from(Offer offer, CustomerDTO customer) {
        return new OfferSnapshot(java.util.UUID.randomUUID().toString(), offer.customerId,
                new Customer(customer.firstName, customer.lastName, customer.email, customer.street,
                        customer.houseNumber, customer.zipCode, customer.city, customer.customerNumber),
                offer.positions.stream().sorted(java.util.Comparator.comparing(
                        (OfferPosition p) -> p.reihenfolge,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                        .map(p -> new Position(p.id, p.hersteller, p.bezeichnung,
                        p.beschreibung, p.menge, p.einheit, p.katalogProduktId, p.einzelPreis,
                        p.positionsPreis, p.reihenfolge, p.type, p.discountRate)).toList(), offer.discount());
    }

    public List<OfferPosition> toPositions() {
        return positions.stream().map(p -> {
            var copy = new OfferPosition();
            copy.id = p.id();
            copy.hersteller = p.hersteller();
            copy.bezeichnung = p.bezeichnung();
            copy.beschreibung = p.beschreibung();
            copy.menge = p.menge();
            copy.einheit = p.einheit();
            copy.katalogProduktId = p.katalogProduktId();
            copy.einzelPreis = p.einzelPreis();
            copy.positionsPreis = p.positionsPreis();
            copy.discountRate = p.discountRate();
            copy.reihenfolge = p.reihenfolge();
            copy.type = p.type();
            return copy;
        }).toList();
    }
}
