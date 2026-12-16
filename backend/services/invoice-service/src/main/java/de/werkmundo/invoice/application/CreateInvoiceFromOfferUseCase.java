package de.werkmundo.invoice.application;

import de.werkmundo.invoice.domain.Invoice;
import de.werkmundo.invoice.domain.InvoicePositionType;
import de.werkmundo.invoice.domain.InvoiceRepository;
import de.werkmundo.invoice.infrastructure.offer.InvoiceOfferLoader;
import de.werkmundo.invoice.infrastructure.offer.OfferPositionResponse;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.NotAuthorizedException;
import jakarta.ws.rs.WebApplicationException;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@ApplicationScoped
public class CreateInvoiceFromOfferUseCase {

    private final InvoiceOfferLoader offerLoader;
    private final CreateInvoiceDraftUseCase createDraft;
    private final Instance<InvoiceRepository> repositories;

    @Inject
    public CreateInvoiceFromOfferUseCase(
            InvoiceOfferLoader offerLoader,
            CreateInvoiceDraftUseCase createDraft,
            Instance<InvoiceRepository> repositories) {

        this.offerLoader = offerLoader;
        this.createDraft = createDraft;
        this.repositories = repositories;
    }

    // Bestehende interne Aufrufe behandeln wir als neue Erstellungsaufträge.
    public Invoice create(
            String businessKey,
            String ownerId,
            String authorization) {

        return create(
                businessKey, ownerId, authorization, UUID.randomUUID());
    }

    public Invoice create(
            String businessKey,
            String ownerId,
            String authorization,
            UUID idempotencyKey) {

        validateRequest(businessKey, ownerId, authorization, idempotencyKey);

        var existing = repositories.get()
                .findByIdempotencyKey(ownerId, idempotencyKey);

        if (existing.isPresent()) {
            Invoice invoice = existing.get();

            if (!businessKey.equals(invoice.offerBusinessKey())) {
                throw new WebApplicationException(
                        "Der Idempotenzschlüssel wurde bereits "
                                + "für ein anderes Angebot verwendet",
                        409);
            }

            return invoice;
        }

        var existingForOffer = repositories.get().findByOffer(ownerId, businessKey);
        if (existingForOffer.isPresent()) {
            return existingForOffer.get();
        }

        var offer = offerLoader.load(businessKey, ownerId, authorization);
        List<InvoicePositionInput> positions = offer.positions().stream()
                .map(this::requirePosition)
                .sorted(Comparator.comparing(
                        OfferPositionResponse::reihenfolge,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .map(this::toInput)
                .toList();

        return createDraft.create(
                ownerId,
                offer.businessKey(),
                offer.kundendaten(),
                positions,
                idempotencyKey,
                offer.discount()
        );
    }

    private void validateRequest(
            String businessKey,
            String ownerId,
            String authorization,
            UUID idempotencyKey) {

        if (businessKey == null || businessKey.isBlank()) {
            throw new BadRequestException(
                    "Die Angebotsreferenz darf nicht fehlen");
        }

        if (idempotencyKey == null) {
            throw new BadRequestException(
                    "Der Idempotenzschlüssel darf nicht fehlen");
        }

        if (ownerId == null || ownerId.isBlank()) {
            throw new NotAuthorizedException("Bearer");
        }

        if (authorization == null
                || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)
                || authorization.substring(7).isBlank()) {
            throw new NotAuthorizedException("Bearer");
        }
    }

    private OfferPositionResponse requirePosition(
            OfferPositionResponse position) {

        if (position == null) {
            throw new WebApplicationException(
                    "Das Angebot enthält eine leere Position",
                    422);
        }

        return position;
    }

    private InvoicePositionInput toInput(OfferPositionResponse position) {
        InvoicePositionType type;

        try {
            if (position.type() == null) {
                throw new IllegalArgumentException();
            }

            type = InvoicePositionType.valueOf(position.type());
        } catch (IllegalArgumentException exception) {
            throw new WebApplicationException(
                    "Das Angebot enthält einen ungültigen Positionstyp",
                    422);
        }

        return new InvoicePositionInput(
                position.hersteller(),
                position.bezeichnung(),
                position.menge(),
                position.einheit(),
                position.katalogProduktId(),
                position.einzelPreis(),
                type
        );
    }
}
