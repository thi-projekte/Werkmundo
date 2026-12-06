package de.werkmundo.offer.invoice;

import de.werkmundo.offer.invoice.dto.CreateInvoiceRequest;
import de.werkmundo.offer.invoice.dto.InvoiceResponse;
import de.werkmundo.offer.infrastructure.InvoiceNumberGenerator;
import de.werkmundo.offer.offer.Offer;
import de.werkmundo.offer.offer.OfferPosition;
import de.werkmundo.offer.processengine.ProcessEngineClient;
import de.werkmundo.offer.user.CustomerDTO;
import de.werkmundo.offer.user.UserServiceClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.control.ActivateRequestContext;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.WebApplicationException;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.logging.Logger;

import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import de.werkmundo.offer.common.OfferPositionType;
import jakarta.persistence.LockModeType;
import java.math.RoundingMode;

/**
 * Service zur Erstellung und Verwaltung von Rechnungen.
 *
 * <p>Rechnungen werden aus Angeboten im Status ANGENOMMEN erzeugt.
 * Die Rechnungspositionen werden aus den OfferPosition-Einträgen kopiert.
 * Kundendaten werden als Snapshot zum Erstellungszeitpunkt gespeichert.
 */
@ApplicationScoped
public class InvoiceService {

    private static final Logger LOG = Logger.getLogger(InvoiceService.class);

    @Inject
    @RestClient
    UserServiceClient userServiceClient;

    @Inject
    ProcessEngineClient processEngineClient;

    @Inject
    InvoiceNumberGenerator invoiceNumberGenerator;

    @Inject
    ObjectMapper objectMapper;

    /**
     * Erstellt eine neue Rechnung aus einem Angebot mit Status ANGENOMMEN.
     *
     * <p>Ablauf:
     * <ol>
     *   <li>Angebot laden; 404 wenn nicht gefunden</li>
     *   <li>Status-Prüfung ANGENOMMEN; 409 wenn abweichend</li>
     *   <li>Nächste Rechnungsnummer generieren: RE-{Jahr}-{NNN}</li>
     *   <li>Invoice mit Kundendaten-Snapshot anlegen</li>
     *   <li>InvoicePosition-Einträge aus OfferPosition kopieren</li>
     *   <li>Persistieren, HTTP 201</li>
     * </ol>
     *
     * @param request Anfrageobjekt mit businessKey
     * @return die erzeugte Rechnung als DTO
     */
    @Transactional
    public InvoiceResponse createInvoice(CreateInvoiceRequest request) {
        return createInvoice(request, false);
    }

    @Transactional
    public InvoiceResponse createInvoice(CreateInvoiceRequest request, boolean assignNumber) {

        // 1. Angebot laden
        Offer offer = Offer.find("businessKey", request.businessKey)
                .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (offer == null) {
            throw new WebApplicationException(
                    "Angebot mit businessKey " + request.businessKey + " nicht gefunden", 404);
        } else {
            Log.info("Angebot " + request.businessKey + " erfolgreich geladen.");
        }

        Log.info("Angebot " + request.businessKey + " ist vor der Statusprüfung in Status " + offer.status);
        // 2. Status-Prüfung
        if (!Offer.STATUS_ANGENOMMEN.equals(offer.status)) {
            throw new WebApplicationException(
                    "Angebot mit businessKey " + request.businessKey
                    + " befindet sich nicht im Status ANGENOMMEN (aktuell: " + offer.status + ")",
                    409);
        } else {
            Log.info("Angebot " + request.businessKey + " in Status " + offer.status);
        }

        Invoice existing = Invoice.find("offerBusinessKey", offer.businessKey).firstResult();
        if (existing != null) {
            return InvoiceResponse.fromEntity(existing);
        }

        // 3. Kundendaten-Snapshot laden
        CustomerDTO customer = userServiceClient.getCustomer(Long.parseLong(offer.customerId));
        if (customer == null) {
            throw new WebApplicationException(
                    "Kundendaten für customerId " + offer.customerId + " nicht verfügbar", 422);
        } else {
            Log.info("Kundendaten erfolgreich geladen.");
        }

        // 4. Invoice anlegen
        Invoice invoice = new Invoice();
        invoice.rechnungsnummer = assignNumber ? invoiceNumberGenerator.nextNumber() : null;
        invoice.offerBusinessKey = offer.businessKey;
        Log.info("Invoice erfolgreich angelegt.");

        // Kundendaten-Snapshot
        invoice.kundeVorname = customer.firstName;
        invoice.kundeNachname = customer.lastName;
        invoice.kundeEmail = customer.email;
        invoice.kundeStrasse = customer.street;
        invoice.kundeHausnummer = customer.houseNumber;
        invoice.kundePlz = customer.zipCode;
        invoice.kundeOrt = customer.city;
        Log.info("Kundendaten-Snapshot erfolgreich initialisiert.");

        // 5. InvoicePosition-Einträge aus OfferPosition kopieren
        for (OfferPosition offerPos : offer.positions) {
            InvoicePosition invoicePos = new InvoicePosition();
            invoicePos.invoice = invoice;
            invoicePos.hersteller = offerPos.hersteller;
            invoicePos.bezeichnung = offerPos.bezeichnung;
            invoicePos.menge = offerPos.menge;
            invoicePos.einheit = offerPos.einheit;
            invoicePos.katalogProduktId = offerPos.katalogProduktId;
            invoicePos.einzelPreis = offerPos.einzelPreis;
            invoicePos.positionsPreis = offerPos.positionsPreis;
            invoicePos.reihenfolge = offerPos.reihenfolge;
            invoicePos.type = offerPos.type;
            invoice.positions.add(invoicePos);
        }
        Log.info("Invoice-Positions erfolgreich initialisiert.");

        // Gesamtpreis berechnen
        invoice.gesamtPreis = invoice.positions.stream()
                .map(p -> p.positionsPreis)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Log.info("Gesamtpreis mit der Summe " + invoice.gesamtPreis + " € berechnet.");

        invoice.persist();

        LOG.infof("Rechnung %s für Angebot %s erstellt.", invoice.id, offer.businessKey);

        return InvoiceResponse.fromEntity(invoice);
    }

    /**
     * Gibt alle Rechnungen sortiert nach Erstellungsdatum absteigend zurück.
     *
     * @return Liste aller Rechnungen als DTOs
     */
    @Transactional
    public List<InvoiceResponse> getAllInvoicesSorted(String handwerkerId) {
        List<Invoice> invoices = Invoice.find(
                "offerBusinessKey IN (SELECT businessKey FROM Offer WHERE handwerkerId = ?1)",
                io.quarkus.panache.common.Sort.by("createdAt").descending(),
                handwerkerId).list();
        return invoices.stream()
                .map(InvoiceResponse::fromEntity)
                .toList();
    }

    public record PositionInput(
        Long id,
        String bezeichnung,
        BigDecimal menge,
        String einheit,
        BigDecimal einzelPreis
) {}

@Transactional
public InvoiceResponse savePositions(Long id, String ownerId, List<PositionInput> positions) {
    Invoice invoice = lockOwnedInvoice(id, ownerId);
    if (invoice.rechnungsnummer != null) {
        throw new WebApplicationException("Die Rechnung wurde bereits nummeriert.", 409);
    }

    replacePositions(invoice, positions);
    return InvoiceResponse.fromEntity(invoice);
}

@Transactional
public InvoiceResponse prepareSending(Long id, String ownerId, List<PositionInput> positions) {
    Invoice invoice = lockOwnedInvoice(id, ownerId);

    if (invoice.sentAt != null) {
        throw new WebApplicationException("Die Rechnung wurde bereits versendet.", 409);
    }
    if (invoice.kundeEmail == null || invoice.kundeEmail.isBlank()) {
        throw new WebApplicationException("Die Kunden-E-Mail fehlt.", 400);
    }
    if (invoice.rechnungsnummer == null) {
        replacePositions(invoice, positions);
        invoice.rechnungsnummer = invoiceNumberGenerator.nextNumber();
    }

    return InvoiceResponse.fromEntity(invoice);
}

@Transactional
public InvoiceResponse markSent(Long id, String ownerId) {
    Invoice invoice = lockOwnedInvoice(id, ownerId);
    if (invoice.rechnungsnummer == null) {
        throw new WebApplicationException("Die Rechnung hat noch keine Nummer.", 409);
    }
    if (invoice.sentAt == null) {
        invoice.sentAt = LocalDateTime.now();
    }
    return InvoiceResponse.fromEntity(invoice);
}

private Invoice lockOwnedInvoice(Long id, String ownerId) {
    Invoice invoice = Invoice.find(
            "id = ?1 AND offerBusinessKey IN "
                    + "(SELECT businessKey FROM Offer WHERE handwerkerId = ?2)",
            id, ownerId)
            .withLock(LockModeType.PESSIMISTIC_WRITE)
            .firstResult();

    if (invoice == null) {
        throw new WebApplicationException("Rechnung nicht gefunden.", 404);
    }
    return invoice;
}

private void replacePositions(Invoice invoice, List<PositionInput> inputs) {
    if (inputs == null || inputs.isEmpty()) {
        throw new WebApplicationException("Mindestens eine Position ist erforderlich.", 400);
    }

    var existing = new java.util.HashMap<Long, InvoicePosition>();
    for (InvoicePosition position : invoice.positions) {
        existing.put(position.id, position);
    }

    var ordered = new java.util.ArrayList<InvoicePosition>();
    BigDecimal netAmount = BigDecimal.ZERO;

    for (PositionInput input : inputs) {
        if (input == null || input.bezeichnung() == null || input.bezeichnung().isBlank()
                || input.menge() == null || input.menge().signum() <= 0
                || input.menge().stripTrailingZeros().scale() > 4
                || input.einzelPreis() == null || input.einzelPreis().signum() < 0
                || input.einzelPreis().stripTrailingZeros().scale() > 2) {
            throw new WebApplicationException("Eine Rechnungsposition ist ungültig.", 400);
        }

        InvoicePosition position;
        if (input.id() == null) {
            position = new InvoicePosition();
            position.invoice = invoice;
            position.type = OfferPositionType.OTHER;
            invoice.positions.add(position);
        } else {
            position = existing.remove(input.id());
            if (position == null) {
                throw new WebApplicationException("Unbekannte oder doppelte Positions-ID.", 400);
            }
        }

        position.bezeichnung = input.bezeichnung().trim();
        position.menge = input.menge();
        position.einheit = input.einheit() == null ? "" : input.einheit().trim();
        position.einzelPreis = input.einzelPreis();
        position.positionsPreis = position.menge.multiply(position.einzelPreis)
                .setScale(2, RoundingMode.HALF_UP);
        position.reihenfolge = ordered.size();
        ordered.add(position);
        netAmount = netAmount.add(position.positionsPreis);
    }

    invoice.positions.removeAll(existing.values());
    invoice.gesamtPreis = netAmount;
    invoice.flush();
}

    /**
     * Gibt eine einzelne Rechnung anhand ihrer internen DB-ID zurück.
     *
     * @param id interne ID der Rechnung
     * @return Rechnung als DTO oder wirft 404
     */
    @Transactional
    public InvoiceResponse getInvoiceById(Long id) {
        Invoice invoice = Invoice.findById(id);
        if (invoice == null) {
            throw new WebApplicationException("Rechnung mit ID " + id + " nicht gefunden", 404);
        }
        return InvoiceResponse.fromEntity(invoice);
    }

    /**
     * Gibt die Rechnung zum zugehörigen Angebot anhand des businessKeys zurück.
     *
     * <p>Dies ist der für das Frontend bevorzugte Endpunkt, da das Frontend
     * ausschließlich mit dem businessKey arbeitet und die interne DB-ID nicht kennt.
     *
     * @param offerBusinessKey businessKey des Angebots
     * @return Rechnung als DTO oder wirft 404
     */
    @Transactional
    public InvoiceResponse getInvoiceByOfferBusinessKey(String offerBusinessKey) {
        Invoice invoice = Invoice.find("offerBusinessKey", offerBusinessKey).firstResult();
        if (invoice == null) {
            throw new WebApplicationException(
                    "Keine Rechnung für Angebot mit businessKey " + offerBusinessKey + " gefunden", 404);
        }
        return InvoiceResponse.fromEntity(invoice);
    }

    /**
     * Generiert die nächste Rechnungsnummer im Format RE-{Jahr}-{NNN}.
     *
     * <p>Die laufende Nummer wird aus dem COUNT aller Rechnungen des aktuellen Jahres
     * ermittelt. Der UNIQUE-Constraint auf {@code rechnungsnummer} in der Datenbank
     * sichert Einzigartigkeit auch bei konkurrierenden Zugriffen ab.
     *
     * @return Rechnungsnummer, z.B. "RE-2026-001"
     */
    private String generiereRechnungsnummer() {
        int jahr = LocalDateTime.now().getYear();
        LocalDateTime startOfYear = LocalDateTime.of(jahr, 1, 1, 0, 0, 0);
        LocalDateTime startOfNextYear = LocalDateTime.of(jahr + 1, 1, 1, 0, 0, 0);
        long count = Invoice.count(
                "createdAt >= ?1 and createdAt < ?2", startOfYear, startOfNextYear);
        long naechsteNummer = count + 1;
        return String.format("RE-%d-%03d", jahr, naechsteNummer);
    }

    /**
     * Sendet den erstellten Rechnungsentwurf asynchron an die Process Engine.
     *
     * @param businessKey businessKey des Angebots
     * @param invoice     das erstellte InvoiceResponse-DTO
     * @param authHeader  Authorization-Header des Original-Requests
     */
    @ActivateRequestContext
    public void notifyPe(String businessKey, InvoiceResponse invoice, String authHeader) {
        String rechnungsentwurfJson;
        try {
            rechnungsentwurfJson = objectMapper.writeValueAsString(invoice);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Serialisierung des Rechnungsentwurfs fehlgeschlagen", e);
        }

        processEngineClient.sendRechnungsentwurf(businessKey, rechnungsentwurfJson, authHeader);

        LOG.infof("Rechnungsentwurf für businessKey %s an PE übermittelt.", businessKey);
    }
}
