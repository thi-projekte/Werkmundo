package de.werkmundo.offer.offer;

import de.werkmundo.offer.ai.AiAnalyzeResult;
import de.werkmundo.offer.ai.AiDirectClient;
import de.werkmundo.offer.processengine.ProcessEngineClient;
import io.quarkus.panache.common.Sort;
import io.quarkus.security.ForbiddenException;
import jakarta.inject.Inject;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import de.werkmundo.offer.offer.dto.CreateOfferRequest;
import de.werkmundo.offer.offer.dto.SaveOfferDraftRequest;
import de.werkmundo.offer.offer.dto.OfferChangesRequest;
import de.werkmundo.offer.offer.dto.StructuredOfferPositionDTO;
import de.werkmundo.offer.offer.dto.OfferAcceptanceRequest;
import de.werkmundo.offer.offer.dto.SetArbeitsstundenRequest;
import de.werkmundo.offer.offer.dto.OfferAcceptanceResponse;
import de.werkmundo.offer.offer.dto.UpdateDraftPositionsRequest;
import de.werkmundo.offer.catalog.CatalogServiceClient;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import de.werkmundo.offer.catalog.MaterialResponse;
import de.werkmundo.offer.user.UserServiceClient;
import de.werkmundo.offer.user.AnfahrtskostenKonfiguration;
import de.werkmundo.offer.user.CustomerDTO;
import de.werkmundo.offer.routing.OsrmClient;
import de.werkmundo.offer.routing.RoutingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.WebApplicationException;
import de.werkmundo.offer.offer.dto.OfferResponse;
import de.werkmundo.offer.common.OfferPositionType;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.transaction.Transactional;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;
import java.util.List;
import org.jboss.logging.Logger;

/**
 * Service zur Erstellung und Verwaltung von Angeboten.
 *
 * Enthält die fachliche Logik zum Anlegen eines Angebots sowie
 * zur Übergabe der Angebotsdaten an die Process Engine.
 */
@ApplicationScoped
public class OfferService {

    private static final Logger LOG = Logger.getLogger(OfferService.class);

    @Inject
    ProcessEngineClient processEngineClient;

    @Inject
    AiDirectClient aiDirectClient;

    @Inject
    Event<OfferStatusPeEvents.AngebotAngenommen> angebotAngenommenEvent;

    @Inject
    Event<OfferStatusPeEvents.AngebotAbgelehnt> angebotAbgelehntEvent;

    @Inject
    @RestClient
    CatalogServiceClient catalogServiceClient;

    @Inject
    @RestClient
    UserServiceClient userServiceClient;

    @Inject
    OsrmClient osrmClient;

    @Inject
    ObjectMapper objectMapper;

    /**
     * Erstellt ein neues Angebot.
     *
     * <p>Mit {@code AI_DIRECT_ENABLED=true} (Online-Betrieb ohne Process Engine) wird der
     * ai-service direkt aufgerufen und das Ergebnis als bearbeitbarer Entwurf gespeichert.
     * Sonst wird wie bisher der PE-/KI-Flow über die Process Engine gestartet.
     *
     * <p>Bewusst nicht {@code @Transactional}: der KI-Aufruf dauert mehrere Sekunden und soll
     * keine DB-Transaktion offen halten.
     *
     * @param request Anfrageobjekt mit Kunden-ID und Sprachschnipsel
     * @param userId  Keycloak-sub des Handwerkers
     * @return das erzeugte und persistierte Angebot als DTO
     */
    public OfferResponse createOffer(CreateOfferRequest request, String userId) {
        if (!aiDirectClient.isEnabled()) {
            return createOfferViaProcessEngine(request, userId);
        }
        String businessKey = "angebot-" + UUID.randomUUID();
        AiAnalyzeResult kiErgebnis = aiDirectClient
                .analysiere(businessKey, userId, request.speechSnippet)
                .orElse(null);
        return createOfferFromAiResult(businessKey, request, userId, kiErgebnis);
    }

    /**
     * Legt das Angebot im Direktmodus als {@code ENTWURF} an. Alle KI-Positionen werden als
     * manuelle Positionen ({@link OfferPositionType#OTHER}) übernommen, damit der Handwerker sie
     * in der Angebotsbearbeitung anpassen kann. Hat die KI einen Katalogartikel gewählt, kommen
     * Name, Einheit und Nettopreis aus dem Katalog, sonst bleibt der Preis 0. Die von der KI
     * geschätzte Arbeitsdauer wird mit dem Stundensatz aus dem user-service als Position ergänzt.
     *
     * @param kiErgebnis Ergebnis des ai-service oder {@code null}, wenn die KI nicht geantwortet hat
     */
    @Transactional
    public OfferResponse createOfferFromAiResult(String businessKey, CreateOfferRequest request, String userId,
                                                 AiAnalyzeResult kiErgebnis) {
        Offer offer = new Offer();
        offer.customerId = request.customerId;
        offer.handwerkerId = userId;
        offer.annahmeToken = UUID.randomUUID().toString();
        offer.businessKey = businessKey;
        offer.speechSnippet = request.speechSnippet;
        offer.title = request.title;
        offer.status = Offer.STATUS_ENTWURF;

        OfferStatusHistory history = new OfferStatusHistory();
        history.status = Offer.STATUS_ENTWURF;
        history.offer = offer;
        history.notiz = kiErgebnis != null
                ? "Positionen per KI vorgeschlagen"
                : "KI nicht verfügbar, Positionen manuell erfassen";
        offer.statusHistory.add(history);

        if (kiErgebnis != null) {
            uebernehmeKiPositionen(offer, kiErgebnis);
        }
        berechneGesamtpreis(offer);

        offer.persist();
        return OfferResponse.fromEntity(offer);
    }

    private void uebernehmeKiPositionen(Offer offer, AiAnalyzeResult kiErgebnis) {
        int reihenfolge = 1;
        AiAnalyzeResult.Positionen positionen = kiErgebnis.strukturierteAngebotspositionen();
        if (positionen != null) {
            List<AiAnalyzeResult.Position> alle = new java.util.ArrayList<>();
            if (positionen.leistungen() != null) {
                alle.addAll(positionen.leistungen());
            }
            if (positionen.material() != null) {
                alle.addAll(positionen.material());
            }
            for (AiAnalyzeResult.Position kiPosition : alle) {
                if (kiPosition == null || kiPosition.bezeichnung() == null || kiPosition.bezeichnung().isBlank()) {
                    continue;
                }
                BigDecimal menge = kiPosition.menge() != null && kiPosition.menge() > 0
                        ? BigDecimal.valueOf(kiPosition.menge())
                        : BigDecimal.ONE;
                String bezeichnung = kiPosition.bezeichnung().strip();
                String einheit = kiPosition.einheit() != null && !kiPosition.einheit().isBlank()
                        ? kiPosition.einheit().strip()
                        : "Stk";
                BigDecimal einzelPreis = BigDecimal.ZERO;

                // Von der KI gewaehlter Katalogartikel: Name, Einheit und Nettopreis uebernehmen
                // (wie die Katalogauswahl in der Angebotsbearbeitung). Die Position bleibt eine
                // manuelle Position ohne katalogProduktId, damit sie bearbeitbar bleibt.
                MaterialResponse artikel = katalogArtikel(kiPosition.katalogProduktId(), offer.handwerkerId);
                if (artikel != null) {
                    if (artikel.name != null && !artikel.name.isBlank()) {
                        bezeichnung = artikel.name.strip();
                    }
                    if (artikel.unit != null && !artikel.unit.isBlank()) {
                        einheit = artikel.unit.strip();
                    }
                    einzelPreis = artikel.netPriceEur().orElse(BigDecimal.ZERO);
                }

                offer.positions.add(manuellePosition(offer, bezeichnung,
                        kiPosition.beschreibung(), menge, einheit, einzelPreis, reihenfolge++));
            }
        }

        Double stunden = kiErgebnis.geschaetzteArbeitsdauerStunden();
        List<AiAnalyzeResult.Arbeitszeit> arbeitszeiten = kiErgebnis.arbeitszeiten() == null
                ? List.of()
                : kiErgebnis.arbeitszeiten().stream()
                        .filter(a -> a != null && a.stunden() != null && a.stunden() > 0)
                        .toList();
        if (!arbeitszeiten.isEmpty()) {
            // Je ausgesprochener Gruppe ("7 Meisterstunden") eine Position mit dem Satz aus dem Profil.
            Stundensaetze saetze = ladeStundensaetze();
            for (AiAnalyzeResult.Arbeitszeit arbeitszeit : arbeitszeiten) {
                String gruppe = arbeitszeit.gruppe() == null || arbeitszeit.gruppe().isBlank()
                        ? null : arbeitszeit.gruppe().strip();
                offer.positions.add(manuellePosition(offer,
                        gruppe == null ? "Arbeitszeit" : "Arbeitszeit " + gruppe, null,
                        BigDecimal.valueOf(arbeitszeit.stunden()), "h", saetze.fuer(gruppe), reihenfolge++));
            }
            if (stunden == null) {
                stunden = arbeitszeiten.stream().mapToDouble(AiAnalyzeResult.Arbeitszeit::stunden).sum();
            }
        } else if (stunden != null && stunden > 0) {
            offer.positions.add(manuellePosition(offer, "Arbeitszeit", null,
                    BigDecimal.valueOf(stunden), "h", ladeStundensaetze().fuer(null), reihenfolge));
        }

        offer.korrekturvorschlaege = kiErgebnis.korrekturvorschlaege() != null
                ? new java.util.ArrayList<>(kiErgebnis.korrekturvorschlaege())
                : new java.util.ArrayList<>();
        offer.geschaetzteArbeitsdauerStunden = stunden != null ? BigDecimal.valueOf(stunden) : null;
    }

    /** Laedt Standard-Stundensatz und Verrechnungssaetze je Gruppe; Fehler → Satz 0. */
    private Stundensaetze ladeStundensaetze() {
        BigDecimal standard = null;
        List<de.werkmundo.offer.user.LaborRatesResponse.Satz> gruppen = List.of();
        try {
            var antwort = userServiceClient.getStundensatz();
            if (antwort != null && antwort.stundensatz != null && antwort.stundensatz.signum() > 0) {
                standard = antwort.stundensatz;
            }
        } catch (Exception e) {
            LOG.warnf("Stundensatz nicht abrufbar: %s", e.getMessage());
        }
        try {
            var antwort = userServiceClient.getVerrechnungssaetze();
            if (antwort != null && antwort.verrechnungssaetze != null) {
                gruppen = antwort.verrechnungssaetze;
            }
        } catch (Exception e) {
            LOG.warnf("Verrechnungssaetze nicht abrufbar: %s", e.getMessage());
        }
        return new Stundensaetze(standard, gruppen);
    }

    /**
     * Stundensaetze des Handwerkers. {@link #fuer(String)}: Satz der genannten Gruppe
     * ("Meister" passt auch zu "Meisterin"), sonst der Standard-Stundensatz, sonst der erste
     * hinterlegte Gruppensatz, sonst 0 (dann traegt der Handwerker den Preis selbst ein).
     */
    record Stundensaetze(BigDecimal standard, List<de.werkmundo.offer.user.LaborRatesResponse.Satz> gruppen) {

        BigDecimal fuer(String gruppe) {
            List<de.werkmundo.offer.user.LaborRatesResponse.Satz> gueltig = gruppen.stream()
                    .filter(s -> s != null && s.gruppe != null && s.stundensatz != null)
                    .toList();
            if (gruppe != null) {
                String g = normalisiere(gruppe);
                for (var satz : gueltig) {
                    String n = normalisiere(satz.gruppe);
                    if (n.equals(g) || n.startsWith(g) || g.startsWith(n)) {
                        return satz.stundensatz;
                    }
                }
            }
            if (standard != null) {
                return standard;
            }
            return gueltig.isEmpty() ? BigDecimal.ZERO : gueltig.get(0).stundensatz;
        }

        private static String normalisiere(String s) {
            return s.strip().toLowerCase(java.util.Locale.GERMAN);
        }
    }

    /**
     * Laedt den von der KI gewaehlten Katalogartikel (mit dem Token des Handwerkers).
     * {@code null} ohne ID oder wenn der Artikel nicht geladen werden kann - die Position wird
     * dann wie bisher ohne Preis uebernommen.
     */
    private MaterialResponse katalogArtikel(String katalogProduktId, String handwerkerId) {
        if (katalogProduktId == null || katalogProduktId.isBlank()) {
            return null;
        }
        try {
            return catalogServiceClient.getMaterial(UUID.fromString(katalogProduktId.strip()), handwerkerId);
        } catch (IllegalArgumentException e) {
            LOG.warnf("KI lieferte keine gueltige Katalog-ID '%s', Position ohne Preis", katalogProduktId);
        } catch (Exception e) {
            LOG.warnf("Katalogartikel %s nicht abrufbar, Position ohne Preis: %s", katalogProduktId, e.getMessage());
        }
        return null;
    }

    private static OfferPosition manuellePosition(Offer offer, String bezeichnung, String beschreibung,
                                                  BigDecimal menge, String einheit, BigDecimal einzelPreis,
                                                  int reihenfolge) {
        OfferPosition position = new OfferPosition();
        position.offer = offer;
        position.type = OfferPositionType.OTHER;
        position.bezeichnung = bezeichnung;
        position.beschreibung = beschreibung;
        position.menge = menge;
        position.einheit = einheit;
        position.einzelPreis = einzelPreis.setScale(2, RoundingMode.HALF_UP);
        position.positionsPreis = menge.multiply(position.einzelPreis).setScale(2, RoundingMode.HALF_UP);
        position.katalogProduktId = null;
        position.reihenfolge = reihenfolge;
        return position;
    }

    /**
     * Bisheriger Weg: Angebot speichern und den PE-/KI-Flow über die Process Engine starten.
     */
    @Transactional
    public OfferResponse createOfferViaProcessEngine(CreateOfferRequest request, String jwtToken) {

        Offer offer = new Offer();

        offer.customerId = request.customerId;
        offer.handwerkerId = jwtToken;
        offer.annahmeToken = UUID.randomUUID().toString();
        offer.businessKey = "angebot-" + UUID.randomUUID();
        offer.speechSnippet = request.speechSnippet;
        offer.title = request.title;
        offer.status = Offer.STATUS_IN_BEARBEITUNG;

        OfferStatusHistory history = new OfferStatusHistory();
        history.status = Offer.STATUS_IN_BEARBEITUNG;
        history.offer = offer;
        offer.statusHistory.add(history);

        offer.persist();

        // OS-5: PE-Benachrichtigung darf das bereits persistierte Angebot nicht
        // zurückrollen. Ein PE-Fehler wird geloggt, aber nicht weitergeworfen.
        try {
            processEngineClient.sendAngebotPayload(offer.businessKey, offer.customerId, offer.handwerkerId,
                    request.speechSnippet, null);
        } catch (Exception e) {
            LOG.errorf(e, "Angebot %s wurde gespeichert, aber die PE-Nachricht 'angebotPayload' konnte nicht zugestellt werden.",
                    offer.businessKey);
        }

        return OfferResponse.fromEntity(offer);
    }

    /**
     * Speichert einen nicht zugeordneten Angebotsentwurf, ohne den PE-/KI-Flow
     * zu starten.
     */
    @Transactional
    public OfferResponse saveDraft(SaveOfferDraftRequest request, String handwerkerId) {
        Offer offer = new Offer();
        offer.handwerkerId = handwerkerId;
        offer.businessKey = "angebot-" + UUID.randomUUID();
        offer.title = request.title.trim();
        offer.speechSnippet = request.speechSnippet.trim();
        offer.status = Offer.STATUS_ENTWURF;

        OfferStatusHistory history = new OfferStatusHistory();
        history.status = Offer.STATUS_ENTWURF;
        history.offer = offer;
        offer.statusHistory.add(history);

        offer.persist();
        return OfferResponse.fromEntity(offer);
    }


    @Transactional
    public OfferResponse updateDraftPositions(
            String businessKey,
            String handwerkerId,
            UpdateDraftPositionsRequest request) {

        Offer offer = findOwnOfferOrThrow(businessKey, handwerkerId);

        if (!Offer.STATUS_ENTWURF.equals(offer.status)) {
            throw new jakarta.ws.rs.WebApplicationException(
                    "Positionen können hier nur im Entwurfsstatus geändert werden",
                    409);
        }

        boolean containsSpecialPositions = offer.positions.stream()
                .anyMatch(position ->
                        position.type != OfferPositionType.OTHER
                        || position.katalogProduktId != null);

        if (containsSpecialPositions) {
            throw new jakarta.ws.rs.WebApplicationException(
                    "Dieser Bearbeitungsweg unterstützt bisher "
                            + "ausschließlich manuelle Positionen",
                    409);
        }

        var updatedPositions = new java.util.ArrayList<OfferPosition>();
        BigDecimal total = new BigDecimal("0.00");

        for (int index = 0; index < request.positions().size(); index++) {
            var input = request.positions().get(index);

            BigDecimal unitPrice = input.einzelPreis().setScale(
                    2, java.math.RoundingMode.UNNECESSARY);

            BigDecimal positionPrice = input.menge()
                    .multiply(unitPrice)
                    .setScale(2, java.math.RoundingMode.HALF_UP);

            if (positionPrice.precision() > 15) {
                throw new jakarta.ws.rs.BadRequestException(
                        "Der Betrag einer Position ist zu groß");
            }

            OfferPosition position = new OfferPosition();
            position.offer = offer;
            position.bezeichnung = input.bezeichnung().strip();
            position.menge = input.menge();
            position.einheit = input.einheit().strip();
            position.einzelPreis = unitPrice;
            position.positionsPreis = positionPrice;
            position.reihenfolge = index + 1;
            position.type = OfferPositionType.OTHER;

            updatedPositions.add(position);
            total = total.add(positionPrice);
        }

        if (total.precision() > 15) {
            throw new jakarta.ws.rs.BadRequestException(
                    "Die Nettogesamtsumme ist zu groß");
        }

        offer.positions.clear();
        offer.positions.addAll(updatedPositions);
        offer.gesamtPreis = total;

        return OfferResponse.fromEntity(offer);
    }


    @Transactional
    public OfferResponse assignCustomer(
            String businessKey,
            String handwerkerId,
            Long customerId) {

        if (customerId == null || customerId <= 0) {
            throw new jakarta.ws.rs.BadRequestException(
                    "Eine gültige Kunden-ID ist erforderlich");
        }

        Offer offer = findOwnOfferOrThrow(businessKey, handwerkerId);

        if (!Offer.STATUS_ENTWURF.equals(offer.status)) {
            throw new jakarta.ws.rs.WebApplicationException(
                    "Der Kunde kann nur bei einem Angebotsentwurf geändert werden",
                    409);
        }

        var customer = userServiceClient.getCustomer(customerId);

        if (customer == null || !customerId.equals(customer.id)) {
            throw new jakarta.ws.rs.WebApplicationException(
                    "Der User-Service hat keine passenden Kundendaten geliefert",
                    502);
        }

        offer.customerId = customerId.toString();

        return OfferResponse.fromEntity(offer);
    }



    /**
     * Ruft alle Angebote sortiert nach Erstellungsdatum ab (neueste zuerst).
     * Wird in einer Transaktion ausgeführt, um LazyInitializationExceptions zu
     * vermeiden.
     *
     * @return Liste aller Angebote als DTOs
     */
    @Transactional
    public List<OfferResponse> getAllOffersSorted(String handwerkerId) {
        List<Offer> offers = Offer.find(
                "handwerkerId = ?1",
                Sort.by("createdAt").descending(),
                handwerkerId
        ).list();
        return offers.stream()
                .map(OfferResponse::fromEntity)
                .toList();
    }

    /**
     * Ruft ein bestimmtes Angebot anhand seines businessKeys ab.
     * Wird in einer Transaktion ausgeführt, damit das Mapping auf das DTO
     * (inkl. der Lazy-Collections positions, statusHistory, korrekturvorschlaege)
     * innerhalb einer aktiven Persistence-Session erfolgt und keine
     * LazyInitializationException auftritt.
     *
     * @param businessKey businessKey des Angebots
     * @return das Angebot als DTO oder null falls nicht gefunden
     */
    @Transactional
    public OfferResponse getOfferByBusinessKey(String businessKey, String userId) {
        Offer offer = findOwnOfferOrThrow(businessKey, userId);
        return OfferResponse.fromEntity(offer);
    }

    /**
     * Initialisiert oder aktualisiert ein Angebot auf Basis eines KI-Ergebnisses
     * oder den Änderungen des Handwerkers im Frontend:
     * - Prüft, ob das Angebot existiert und sich in einem gültigen Status befindet
     * (IN_BEARBEITUNG oder KI_FERTIG).
     * - Entfernt bei bestehenden KI_FERTIG-Angeboten die bisherigen
     * Materialpositionen
     * und ersetzt sie durch die neuen KI-/Frontend-Positionen.
     * - Lädt für jede Materialposition den Preis vom catalog-service (Stub).
     * - Persistiert alle Angebotspositionen inklusive optionaler Anfahrtskosten.
     * - Setzt beim ersten KI-Durchlauf den Status auf KI_FERTIG und legt einen
     * OfferStatusHistory-Eintrag an.
     *
     * <p>
     * Die Process Engine wird hier NICHT mehr informiert. Das geschieht erst,
     * wenn der Handwerker seine Arbeitsstunden eingetragen und bestätigt hat
     * (via {@link #setArbeitsstunden(Long, SetArbeitsstundenRequest)}).
     *
     * @param id      ID des Angebots
     * @param request AI- oder Frontend-Result-Daten für die Angebotspositionen
     */
    @Transactional
    public void initializeOrUpdateOfferFromAiOrFrontend(String businessKey, OfferChangesRequest request) {
        Offer offer = Offer.find("businessKey", businessKey).firstResult();

        if (offer == null) {
            throw new WebApplicationException("Angebot mit BusinessKey " + businessKey + " nicht gefunden", 404);
        }

        if (!Offer.STATUS_IN_BEARBEITUNG.equals(offer.status) && !Offer.STATUS_KI_FERTIG.equals(offer.status)) {
            throw new WebApplicationException("Angebot mit BusinessKey " + businessKey
                    + " befindet sich nicht im Status IN_BEARBEITUNG oder KI_FERTIG", 409);
        }

        if (Offer.STATUS_KI_FERTIG.equals(offer.status)) {
            offer.status = Offer.STATUS_IN_BEARBEITUNG;
        }

        int reihenfolge = 1;
        // =========================
        // 1. KOMPLETT RESET (WICHTIG)
        // =========================
        offer.positions.removeIf(p -> p.type == OfferPositionType.MATERIAL);

        OfferPosition existingAnfahrt = offer.positions.stream()
                .filter(p -> p.type == OfferPositionType.ANFAHRT)
                .findFirst()
                .orElse(null);

        // =========================
        // 2. MATERIAL NEU
        // =========================
        // Nur die material-Liste der KI wird zu Angebotspositionen — Leistungen
        // werden bewusst ignoriert (kein LEISTUNG-Typ im Angebot).
        List<StructuredOfferPositionDTO> materialPositionen =
                request.strukturierteAngebotspositionen != null
                        && request.strukturierteAngebotspositionen.material != null
                        ? request.strukturierteAngebotspositionen.material
                        : java.util.List.of();
        for (StructuredOfferPositionDTO posDto : materialPositionen) {
            BigDecimal preis = BigDecimal.ZERO;
            // Hersteller UND Beschreibung stammen aus dem Katalogprodukt. Der Hersteller faellt
            // mangels Alternative auf das (i.d.R. leere) DTO zurueck; die Beschreibung bewusst
            // NICHT: ohne Katalogtreffer bleibt sie leer, damit auf dem Angebot sichtbar ist,
            // dass die Position keinen Treffer hat — statt eine KI-Beschreibung vorzutaeuschen.
            String hersteller = posDto.hersteller;
            String beschreibung = null;
            if (posDto.katalogProduktId != null) {
                try {
                    UUID materialId = UUID.fromString(posDto.katalogProduktId);
                    // X-Handwerker-Id mitgeben: nötig, wenn der Aufruf vom technischen Caller (PE)
                    // mit process-engine-Token kommt (catalog ermittelt den Owner dann aus dem Header).
                    // Im User-Flow ignoriert der catalog-service den Header.
                    MaterialResponse material = catalogServiceClient.getMaterial(materialId, offer.handwerkerId);
                    if (material != null) {
                        if (material.price != null) {
                            preis = material.price;
                        }
                        if (material.manufacturer != null && !material.manufacturer.isBlank()) {
                            hersteller = material.manufacturer;
                        }
                        if (material.description != null && !material.description.isBlank()) {
                            // "Art.-Nr. XXX - "-Praefix aus der Katalog-Beschreibung entfernen
                            // (technische Vorsilbe gehoert nicht auf ein Kunden-Angebot).
                            String d = material.description;
                            int sep = d.startsWith("Art.-Nr.") ? d.indexOf(" - ") : -1;
                            beschreibung = (sep >= 0 ? d.substring(sep + 3) : d).trim();
                        }
                    }
                } catch (jakarta.ws.rs.NotFoundException e) {
                    LOG.warnf("Material mit ID %s nicht im Catalog gefunden, Preis wird auf 0 gesetzt",
                            posDto.katalogProduktId);
                } catch (IllegalArgumentException e) {
                    LOG.warnf("Ungültige UUID für katalogProduktId '%s', Preis wird auf 0 gesetzt",
                            posDto.katalogProduktId);
                } catch (Exception e) {
                    LOG.warnf("Catalog-Service nicht erreichbar für ID %s, Preis wird auf 0 gesetzt: %s",
                            posDto.katalogProduktId, e.getMessage());
                }
            }

            OfferPosition position = new OfferPosition();
            position.type = OfferPositionType.MATERIAL;
            position.offer = offer;
            position.hersteller = hersteller;
            position.bezeichnung = posDto.bezeichnung;
            position.beschreibung = beschreibung;
            position.menge = posDto.menge;
            position.einheit = posDto.einheit;
            position.katalogProduktId = posDto.katalogProduktId;
            position.einzelPreis = preis;
            position.positionsPreis = (position.einzelPreis != null && position.menge != null)
                    ? position.einzelPreis.multiply(position.menge)
                    : null;
            position.reihenfolge = reihenfolge++;

            offer.positions.add(position);
        }

        // =========================
        // 3. ANFAHRT IMMER NEU SETZEN
        // =========================
        try {
            AnfahrtskostenKonfiguration konfig = userServiceClient.getAnfahrtskostenKonfiguration();

            BigDecimal anfahrtspreis;
            String einheit;
            BigDecimal menge;

            if ("PAUSCHALE".equals(konfig.modell)) {
                // OS-7: Pauschale benötigt keine Distanz/Kundenadresse — Routing und
                // Adressermittlung werden NICHT aufgerufen.
                anfahrtspreis = berechneAnfahrtskosten(konfig, null);
                einheit = "pauschal";
                menge = BigDecimal.ONE;
                LOG.debugf("Anfahrtskosten-Position angelegt: Modell=PAUSCHALE, Preis=%s €", anfahrtspreis);
            } else {
                // NUR_KM und PAUSCHALE_PLUS_KM benötigen die Distanz und damit die Kundenadresse
                String kundenadresse = ermittleKundenadresse(offer.customerId);
                BigDecimal distanzKm = osrmClient.getDistanzKm(konfig.adresse, kundenadresse);
                anfahrtspreis = berechneAnfahrtskosten(konfig, distanzKm);
                einheit = "km";
                menge = distanzKm;
                LOG.debugf("Anfahrtskosten-Position angelegt: Modell=%s, Distanz=%s km, Preis=%s €",
                        konfig.modell, distanzKm, anfahrtspreis);
            }

            OfferPosition anfahrtsPosition = (existingAnfahrt != null)
                    ? existingAnfahrt
                    : new OfferPosition();
            anfahrtsPosition.type = OfferPositionType.ANFAHRT;
            anfahrtsPosition.offer = offer;
            anfahrtsPosition.bezeichnung = "Anfahrtskosten";
            anfahrtsPosition.einheit = einheit;
            anfahrtsPosition.menge = menge;
            anfahrtsPosition.einzelPreis = null;
            anfahrtsPosition.positionsPreis = anfahrtspreis;
            anfahrtsPosition.katalogProduktId = null;
            anfahrtsPosition.reihenfolge = reihenfolge;

            if (existingAnfahrt == null) {
                offer.positions.add(anfahrtsPosition);
            }

        } catch (RoutingException e) {
            // Erwartbarer Fall (Adresse nicht geokodierbar, OSRM nicht erreichbar) → Warnung
            LOG.warnf("Anfahrtskosten konnten nicht berechnet werden, Position wird übersprungen: %s",
                    e.getMessage());
        } catch (Exception e) {
            // OS-6: Unerwartete Fehler (User-Service down, Konfig fehlerhaft, NPE) laut mit
            // Stacktrace loggen, damit sie im Test nicht stillschweigend untergehen.
            LOG.errorf(e, "Unerwarteter Fehler bei Anfahrtskostenberechnung, Position wird übersprungen.");
        }

        berechneGesamtpreis(offer);

        // =========================
        // 4. STATUS
        // =========================
        offer.status = Offer.STATUS_KI_FERTIG;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = offer;
        history.status = Offer.STATUS_KI_FERTIG;
        offer.statusHistory.add(history);

        // OS-11: Korrekturvorschläge am Angebot persistieren, damit sie auch über die
        // GET-Endpunkte (und nicht nur im PE-Entwurf) verfügbar sind.
        offer.korrekturvorschlaege = request.korrekturvorschlaege != null
                ? new java.util.ArrayList<>(request.korrekturvorschlaege)
                : new java.util.ArrayList<>();

        // Von der KI geschätzte Arbeitsdauer (nur gesetzt, wenn ausgesprochen) als
        // Vorbelegung fürs Frontend übernehmen. Bleibt null, wenn die KI nichts liefert.
        offer.geschaetzteArbeitsdauerStunden = request.geschaetzteArbeitsdauerStunden;

        offer.persist();

        // Die PE-Korrelation "angebotsentwurf" wird hier NICHT ausgelöst.
        // Grund: Diese Methode wird synchron aus dem Camunda-Service-Task /ki-ergebnis
        // aufgerufen - der Service-Task hat noch kein 200 OK zurückgegeben, der Prozess
        // steht also noch nicht am Catch Event. Der Versand erfolgt aus setArbeitsstunden(),
        // weil der Endpunkt /arbeitsstunden vom Frontend ausgelöst wird.
    }

    /**
     * Verarbeitet die manuell eingetragene Arbeitsdauer des Handwerkers:
     * - Angebot muss sich im Status KI_FERTIG befinden.
     * - Löscht eine bereits vorhandene Arbeitszeit-Position (Idempotenz bei
     * Korrekturen).
     * - Legt – sofern Stunden > 0 – eine neue Arbeitszeit-Position an (Stunden ×
     * Stundensatz).
     *
     * @param id      ID des Angebots
     * @param request Arbeitsstunden-Eingabe des Handwerkers
     * @return aktualisiertes Angebot als DTO
     */
    @Transactional
    public OfferResponse setArbeitsstunden(String businessKey, String userId, SetArbeitsstundenRequest request) {
        Offer offer = findOwnOfferOrThrow(businessKey, userId);

        if (!Offer.STATUS_KI_FERTIG.equals(offer.status)) {
            throw new WebApplicationException(
                    "Angebot mit businessKey " + businessKey + " befindet sich nicht im Status KI_FERTIG", 409);
        }

        // Idempotenz: bestehende Arbeitszeit-Position entfernen (z. B. bei Korrektur).
        // OS-8: Identifikation über den Positionstyp statt über den Bezeichnungs-String.
        offer.positions.removeIf(p -> p.type == OfferPositionType.ARBEITSZEIT);

        if (request.arbeitsdauerStunden.compareTo(BigDecimal.ZERO) > 0) {
            try {
                BigDecimal stundensatz = userServiceClient.getStundensatz().stundensatz;
                BigDecimal arbeitspreis = stundensatz
                        .multiply(request.arbeitsdauerStunden)
                        .setScale(2, RoundingMode.HALF_UP);

                int naechsteReihenfolge = offer.positions.stream()
                        .mapToInt(p -> p.reihenfolge != null ? p.reihenfolge : 0)
                        .max()
                        .orElse(0) + 1;

                OfferPosition arbeitszeitPosition = new OfferPosition();
                arbeitszeitPosition.offer = offer;
                arbeitszeitPosition.type = OfferPositionType.ARBEITSZEIT;
                arbeitszeitPosition.bezeichnung = "Arbeitszeit";
                arbeitszeitPosition.einheit = "h";
                arbeitszeitPosition.menge = request.arbeitsdauerStunden;
                arbeitszeitPosition.einzelPreis = stundensatz;
                arbeitszeitPosition.positionsPreis = arbeitspreis;
                arbeitszeitPosition.katalogProduktId = null;
                arbeitszeitPosition.reihenfolge = naechsteReihenfolge;

                offer.positions.add(arbeitszeitPosition);
                LOG.debugf("Arbeitszeit-Position angelegt: %s h × %s €/h = %s €",
                        request.arbeitsdauerStunden, stundensatz, arbeitspreis);
            } catch (Exception e) {
                LOG.warnf("Stundensatz konnte nicht abgerufen werden, Arbeitszeit-Position wird übersprungen: %s",
                        e.getMessage());
            }
        } else {
            LOG.debugf("Arbeitsdauer = 0, keine Arbeitszeit-Position angelegt.");
        }

        berechneGesamtpreis(offer);

        offer.persist();
        OfferResponse response = OfferResponse.fromEntity(offer);

        // Die PE erwartet "angebotsentwurf" in jedem Fall - unabhängig davon, ob
        // der Handwerker anschließend genehmigt, ändert oder korrigiert. Erst nach
        // dieser Korrelation läuft der Prozess weiter zum Event-Gateway, an dem das
        // Frontend den nächsten Schritt (genehmigungAngebot / korrekturschnipsel)
        // auswählt.
        String angebotsentwurfJson;
        try {
            angebotsentwurfJson = objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Serialisierung des Angebotsentwurfs fehlgeschlagen", e);
        }

        // OS-5: PE-Fehler darf das persistierte Angebot nicht zurückrollen.
        try {
            processEngineClient.sendAngebotsentwurf(offer.businessKey, angebotsentwurfJson);
        } catch (Exception e) {
            LOG.errorf(e, "Angebot %s wurde gespeichert, aber die PE-Nachricht 'angebotsentwurf' konnte nicht zugestellt werden.",
                    offer.businessKey);
        }

        return response;
    }

    /**
     * Ermittelt die Kundenadresse anhand der customerId.
     * @param customerId ID des Kunden
     * @return Adresse als String für die Geocodierung
     */
    private String ermittleKundenadresse(String customerId) {
        CustomerDTO customer = userServiceClient.getCustomer(Long.parseLong(customerId));
        if (customer == null) {
            throw new IllegalArgumentException("Kunde mit ID " + customerId + " wurde nicht gefunden.");
        }
        if (customer.street == null || customer.street.isBlank() || customer.city == null || customer.city.isBlank()) {
            throw new IllegalArgumentException("Kunde mit ID " + customerId + " besitzt keine vollständige Adresse (Straße/Ort fehlt).");
        }

        String street = customer.street.trim();
        String houseNumber = customer.houseNumber != null ? customer.houseNumber.trim() : "";
        String zipCode = customer.zipCode != null ? customer.zipCode.trim() : "";
        String city = customer.city.trim();

        StringBuilder addressBuilder = new StringBuilder(street);
        if (!houseNumber.isEmpty()) {
            addressBuilder.append(" ").append(houseNumber);
        }
        addressBuilder.append(", ");
        if (!zipCode.isEmpty()) {
            addressBuilder.append(zipCode).append(" ");
        }
        addressBuilder.append(city);

        return addressBuilder.toString();
    }

    /**
     * Berechnet den Anfahrtskostenbetrag je nach konfiguriertem Modell.
     *
     * <p>
     * Für das Modell PAUSCHALE wird {@code distanzKm} nicht benötigt und
     * darf {@code null} sein. Bei {@code *_KM}-Modellen muss ein gültiger
     * Wert übergeben werden.
     *
     * @param konfig    Anfahrtskostenkonfiguration vom user-service
     * @param distanzKm ermittelte Fahrdistanz in km (bei PAUSCHALE ignoriert)
     * @return berechneter Betrag in Euro, gerundet auf 2 Dezimalstellen
     */
    private BigDecimal berechneAnfahrtskosten(AnfahrtskostenKonfiguration konfig, BigDecimal distanzKm) {
        return switch (konfig.modell) {
            case "PAUSCHALE" -> konfig.pauschale.setScale(2, RoundingMode.HALF_UP);
            case "PAUSCHALE_PLUS_KM" -> konfig.pauschale
                    .add(distanzKm.multiply(konfig.kmSatz))
                    .setScale(2, RoundingMode.HALF_UP);
            case "NUR_KM" -> distanzKm.multiply(konfig.kmSatz)
                    .setScale(2, RoundingMode.HALF_UP);
            default -> throw new IllegalArgumentException(
                    "Unbekanntes Anfahrtskostenmodell: " + konfig.modell);
        };
    }

    /**
     * Nimmt ein Angebot über den Annahme-Token an oder lehnt es ab.
     *
     * @param token Der Annahme-Token des Angebots
     * @param request Die Entscheidung des Kunden ("angenommen" oder "abgelehnt")
     * @return DTO mit dem Ergebnis der Entscheidung
     */
    @Transactional
    public OfferAcceptanceResponse acceptOrRejectOffer(String token, OfferAcceptanceRequest request) {
        if (token == null || token.trim().isEmpty()) {
            throw new WebApplicationException("Token darf nicht leer sein", 400);
        }

        Offer offer = Offer.find("annahmeToken", token).firstResult();
        if (offer == null) {
            throw new WebApplicationException("Angebot mit Token nicht gefunden", 404);
        }

        if (Offer.STATUS_ANGENOMMEN.equals(offer.status) || Offer.STATUS_ABGELEHNT.equals(offer.status)) {
            throw new WebApplicationException("Angebot wurde bereits beantwortet (angenommen oder abgelehnt)", 409);
        }

        String entscheidung = request.entscheidung;
        if (!"angenommen".equals(entscheidung) && !"abgelehnt".equals(entscheidung)) {
            throw new WebApplicationException("Ungültige Entscheidung. Erlaubt sind 'angenommen' oder 'abgelehnt'.",
                    400);
        }

        String newStatus = "angenommen".equals(entscheidung) ? Offer.STATUS_ANGENOMMEN : Offer.STATUS_ABGELEHNT;
        offer.status = newStatus;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = offer;
        history.status = newStatus;
        history.notiz = "Entscheidung über öffentlichen Link: " + entscheidung;
        offer.statusHistory.add(history);

        offer.persist();

        // PE benachrichtigen nach Transaktions-Commit (AFTER_SUCCESS),
        // damit der neue Status bereits in der DB sichtbar ist, wenn die PE zurückruft.
        if (Offer.STATUS_ANGENOMMEN.equals(newStatus)) {
            angebotAngenommenEvent.fire(new OfferStatusPeEvents.AngebotAngenommen(offer.businessKey));
        } else {
            angebotAbgelehntEvent.fire(new OfferStatusPeEvents.AngebotAbgelehnt(offer.businessKey));
        }

        return new OfferAcceptanceResponse(entscheidung);
    }

    /**
     * Methode, die den Status eines angenommenen Angebots durch den Handwerker nach
     * KI-Durchlauf entsprechend ändert und abspeichert
     *
     * @param id Angebots-ID des angenommenen Angebots
     */
    @Transactional
    public void acceptAiResult(String businessKey, String userId) {

        Offer offer = findOwnOfferOrThrow(businessKey, userId);

        if (!Offer.STATUS_KI_FERTIG.equals(offer.status)) {
            throw new WebApplicationException("wrong status", 409);
        }

        offer.status = Offer.STATUS_KI_BEARBEITUNG_ABGESCHLOSSEN;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = offer;
        history.status = Offer.STATUS_KI_BEARBEITUNG_ABGESCHLOSSEN;
        history.zeitpunkt = LocalDateTime.now();

        offer.statusHistory.add(history);

        // OS-3: Statusänderung explizit persistieren (Konsistenz zu den übrigen Methoden).
        // Die PE wird hier NICHT informiert: Laut BPMN "angebotskorrektur" sendet das
        // Frontend die Nachricht "genehmigungAngebot" (Message-Flow "Genehmigung" mit
        // Source = Frontend) direkt an die Process Engine. Der offer-service aktualisiert
        // an dieser Stelle nur den Angebotsstatus.
        offer.persist();
    }

    /**
     * Setzt den Status eines Angebots auf VERSANDBEREIT.
     * Wird vom invoice-service aufgerufen, nachdem das PDF-Angebot erfolgreich
     * erstellt wurde.
     *
     * @param businessKey Business-Key des Angebots
     */
    @Transactional
    public void setStatusVersandbereit(String businessKey) {
        Offer offer = Offer.find("businessKey", businessKey).firstResult();
        if (offer == null) {
            throw new WebApplicationException("Angebot mit BusinessKey " + businessKey + " nicht gefunden", 404);
        }

        if (!Offer.STATUS_KI_BEARBEITUNG_ABGESCHLOSSEN.equals(offer.status)) {
            throw new WebApplicationException("Angebot befindet sich nicht im Status KI_BEARBEITUNG_ABGESCHLOSSEN",
                    409);
        }

        offer.status = Offer.STATUS_VERSANDBEREIT;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = offer;
        history.status = Offer.STATUS_VERSANDBEREIT;
        history.zeitpunkt = LocalDateTime.now();
        offer.statusHistory.add(history);

        offer.persist();
    }

    /**
     * Setzt den Status eines Angebots auf VERSENDET.
     * Wird vom invoice-service aufgerufen, nachdem das Angebot erfolgreich versendet wurde.
     *
     * @param businessKey Business-Key des Angebots
     */
    @Transactional
    public void setStatusVersendet(String businessKey) {
        Offer offer = Offer.find("businessKey", businessKey).firstResult();
        if (offer == null) {
            throw new WebApplicationException("Angebot mit BusinessKey " + businessKey + " nicht gefunden", 404);
        }

        if (!Offer.STATUS_VERSANDBEREIT.equals(offer.status)) {
            throw new WebApplicationException("Angebot befindet sich nicht im Status VERSANDBEREIT", 409);
        }

        offer.status = Offer.STATUS_VERSENDET;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = offer;
        history.status = Offer.STATUS_VERSENDET;
        history.zeitpunkt = LocalDateTime.now();
        offer.statusHistory.add(history);

        offer.persist();
    }

    /**
     * Berechnet den Gesamtpreis (Aufsummieren aller Positionen) eines Angebots
     *
     * @param offer Angebots-Objekt, von welchem der Gesamtpreis berechnet werden
     *              soll
     */
    private void berechneGesamtpreis(Offer offer) {
        offer.gesamtPreis = offer.positions.stream()
                .map(p -> p.positionsPreis)
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Methode die überprüft, ob es das gewünschte Angebot gibt und der Aufrufer hierfür berechtigt ist
     * @param businessKey Attribut des Angebots zu Identifizierung eines Angebots
     * @param userId ID des Users aus dem JWT Token zur Überprüfung, ob der Nutzer das Angebot lesen darf
     * @return Angebot
     */
    public Offer findOwnOfferOrThrow(String businessKey, String userId) {
        Offer offer = Offer.find("businessKey", businessKey).firstResult();

        if (offer == null) {
            throw new NotFoundException("Angebot mit businessKey " + businessKey + " nicht gefunden.");
        }

        if (!Objects.equals(offer.handwerkerId, userId)) {
            throw new ForbiddenException("Du bist nicht berechtigt, das Angebot mit businessKey " + businessKey + " zu bearbeiten.");
        }

        return offer;
    }

    /**
     * Ändert den Status eines Angebots manuell durch den Handwerker.
     * Dies ist nur erlaubt, wenn das Angebot sich im Status VERSENDET befindet.
     * Als Ziel-Status sind nur ANGENOMMEN und ABGELEHNT erlaubt.
     * Die Process Engine wird entsprechend benachrichtigt.
     *
     * @param businessKey  Business-Key des Angebots
     * @param targetStatus Der neue Status (nur ANGENOMMEN oder ABGELEHNT erlaubt)
     * @param userId       ID des Handwerkers aus dem JWT
     */
    @Transactional
    public void updateOfferStatusManually(String businessKey, String targetStatus, String userId) {
        Offer offer = findOwnOfferOrThrow(businessKey, userId);

        if (!Offer.STATUS_VERSENDET.equals(offer.status)) {
            throw new WebApplicationException(
                    "Statusänderung nur erlaubt, wenn das Angebot versendet wurde (aktueller Status: " + offer.status + ")",
                    409);
        }

        if (!Offer.STATUS_ANGENOMMEN.equals(targetStatus) && !Offer.STATUS_ABGELEHNT.equals(targetStatus)) {
            throw new WebApplicationException(
                    "Ungültiger Zielstatus. Nur ANGENOMMEN oder ABGELEHNT sind manuell erlaubt.",
                    400);
        }

        offer.status = targetStatus;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = offer;
        history.status = targetStatus;
        history.zeitpunkt = LocalDateTime.now();
        history.notiz = "Manuelle Änderung durch Handwerker";
        offer.statusHistory.add(history);

        offer.persist();

        // PE benachrichtigen nach Transaktions-Commit (AFTER_SUCCESS),
        // damit der neue Status bereits in der DB sichtbar ist, wenn die PE zurückruft.
        if (Offer.STATUS_ANGENOMMEN.equals(targetStatus)) {
            angebotAngenommenEvent.fire(new OfferStatusPeEvents.AngebotAngenommen(offer.businessKey));
        } else {
            angebotAbgelehntEvent.fire(new OfferStatusPeEvents.AngebotAbgelehnt(offer.businessKey));
        }

    }

    /**
     * Ruft die Daten für die öffentliche Angebotsansicht ab.
     *
     * @param token Der sichere Annahme-Token
     * @return Das Angebot als DTO
     */
    @Transactional
    public OfferResponse getPublicOffer(String token) {
        if (token == null || token.trim().isEmpty()) {
            throw new WebApplicationException("Token darf nicht leer sein", 400);
        }

        Offer offer = Offer.find("annahmeToken", token).firstResult();
        if (offer == null) {
            throw new WebApplicationException("Angebot mit Token nicht gefunden", 404);
        }

        // Wir erlauben das Abrufen immer (z.B. auch für die Vorschau),
        // solange der Token stimmt.

        return OfferResponse.fromEntity(offer);
    }
}
