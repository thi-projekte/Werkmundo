package de.werkmundo.invoice.application;

import de.werkmundo.invoice.domain.Invoice;
import de.werkmundo.invoice.domain.InvoiceStatus;
import de.werkmundo.invoice.domain.InvoiceCustomerSnapshot;
import de.werkmundo.invoice.domain.InvoiceRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@ApplicationScoped
public class CreateInvoiceDraftUseCase {

    private final Instance<InvoiceRepository> repositories;

    @Inject
    public CreateInvoiceDraftUseCase(
            Instance<InvoiceRepository> repositories) {
        this.repositories = repositories;
    }

    public Invoice create(
            String ownerId,
            String offerBusinessKey,
            InvoiceCustomerSnapshot customer,
            List<InvoicePositionInput> inputs) {

        Invoice invoice = buildDraft(
                ownerId, offerBusinessKey, customer, inputs, null);

        repositories.get().insert(invoice);

        return invoice;
    }

    public Invoice create(
            String ownerId,
            String offerBusinessKey,
            InvoiceCustomerSnapshot customer,
            List<InvoicePositionInput> inputs,
            UUID idempotencyKey) {

        return create(ownerId, offerBusinessKey, customer, inputs, idempotencyKey, null);
    }

    public Invoice create(String ownerId, String offerBusinessKey, InvoiceCustomerSnapshot customer,
            List<InvoicePositionInput> inputs, UUID idempotencyKey,
            de.werkmundo.invoice.domain.Discount discount) {
        Objects.requireNonNull(
                idempotencyKey, "idempotencyKey darf nicht fehlen");

        Invoice invoice = buildDraft(
                ownerId, offerBusinessKey, customer, inputs, discount);

        return repositories.get().insertOrGet(invoice, idempotencyKey);
    }

    private Invoice buildDraft(
            String ownerId,
            String offerBusinessKey,
            InvoiceCustomerSnapshot customer,
            List<InvoicePositionInput> inputs, de.werkmundo.invoice.domain.Discount discount) {

        if (ownerId == null || ownerId.isBlank()) {
            throw new IllegalArgumentException(
                    "Die Besitzerkennung darf nicht fehlen");
        }

        if (offerBusinessKey == null || offerBusinessKey.isBlank()) {
            throw new IllegalArgumentException(
                    "Die Angebotsreferenz darf nicht fehlen");
        }

        if (customer == null) {
            throw new IllegalArgumentException(
                    "Der Kundendaten-Snapshot darf nicht fehlen");
        }

        var positions = InvoiceCalculator.calculatePositions(inputs);
        var netTotal = InvoiceCalculator.calculateNetTotal(positions);
        if (discount != null) {
            if (positions.stream().noneMatch(p -> p.type() == discount.target())) {
                throw new jakarta.ws.rs.BadRequestException("Keine Position für die Rabattkategorie vorhanden.");
            }
            var base = positions.stream().filter(p -> p.type() == discount.target())
                    .map(p -> p.positionsPreis()).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
            netTotal = netTotal.subtract(discount.amount(base));
        }
        Instant now = Instant.now();

        return new Invoice(
                UUID.randomUUID(),
                ownerId,
                offerBusinessKey,
                null,
                customer,
                netTotal,
                now,
                now,
                positions,
                InvoiceStatus.ENTWURF,
                discount
        );
    }
}
