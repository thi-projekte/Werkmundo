package de.werkmundo.offer.offer;

import de.werkmundo.offer.ai.AiAnalyzeResult;
import de.werkmundo.offer.ai.AiDirectClient;
import de.werkmundo.offer.processengine.EntwurfUebergabe;
import de.werkmundo.offer.processengine.ProcessEngineClient;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import io.quarkus.panache.common.Sort;
import io.quarkus.security.ForbiddenException;
import jakarta.inject.Inject;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import de.werkmundo.offer.offer.dto.CreateOfferRequest;
import de.werkmundo.offer.offer.dto.SaveOfferDraftRequest;
import de.werkmundo.offer.offer.dto.UpdateOfferTitleRequest;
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
import de.werkmundo.offer.infrastructure.OfferNumberGenerator;
import jakarta.persistence.LockModeType;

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
    EntwurfUebergabe entwurfUebergabe;

    /**
     * So lange wartet "Angebot erstellen" im Prozessmodus, bis die Process Engine den Entwurf
     * anlegen lässt (KI über BPMN 03 → 02). 0 = nicht warten.
     */
    @ConfigProperty(name = "process-engine.entwurf-wartezeit-sekunden", defaultValue = "55")
    int entwurfWartezeitSekunden;

    @Inject
    OfferNumberGenerator offerNumberGenerator;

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
    OfferSnapshotCapture snapshotCapture;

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
            return createOfferUeberProcessEngine(request, userId);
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
     * Prozessmodus: Angebot speichern (Transaktion ist danach committed), Angebotsabwicklung über
     * die Nachricht {@code angebotPayload} starten und warten, bis die Engine über BPMN 02
     * "Angebotsentwurf erstellen" das KI-Ergebnis liefert. Dann wird der Entwurf wie im Direktmodus
     * angelegt (Status ENTWURF) und zurückgegeben. Läuft die Wartezeit ab, kommt das Angebot im
     * Status IN_BEARBEITUNG zurück; den Entwurf legt dann der spätere Aufruf der Engine an.
     */
    public OfferResponse createOfferUeberProcessEngine(CreateOfferRequest request, String userId) {
        OfferResponse angelegt = createOfferViaProcessEngine(request, userId);
        String businessKey = angelegt.businessKey;
        CompletableFuture<Optional<AiAnalyzeResult>> kiErgebnis = entwurfUebergabe.anmelden(businessKey);

        // OS-5: PE-Benachrichtigung darf das bereits persistierte Angebot nicht zurückrollen.
        try {
            processEngineClient.sendAngebotPayload(businessKey, angelegt.customerId, userId,
                    request.speechSnippet, null);
        } catch (Exception e) {
            entwurfUebergabe.abmelden(businessKey);
            LOG.errorf(e, "Angebot %s wurde gespeichert, aber die PE-Nachricht 'angebotPayload' konnte nicht zugestellt werden.",
                    businessKey);
            return angelegt;
        }
        if (entwurfWartezeitSekunden <= 0) {
            entwurfUebergabe.abmelden(businessKey);
            return angelegt;
        }
        try {
            Optional<AiAnalyzeResult> ergebnis = kiErgebnis.get(entwurfWartezeitSekunden, TimeUnit.SECONDS);
            return entwurfAnlegen(businessKey, ergebnis.orElse(null));
        } catch (TimeoutException e) {
            LOG.warnf("Angebot %s: Process Engine hat nach %d s noch keinen Entwurf angelegt.",
                    businessKey, entwurfWartezeitSekunden);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            LOG.errorf(e, "Angebot %s: Entwurf konnte nicht übernommen werden.", businessKey);
        }
        entwurfUebergabe.abmelden(businessKey);
        return angelegt;
    }

    /**
     * Legt den Angebotsentwurf aus dem KI-Ergebnis an (wie im Direktmodus): Status ENTWURF,
     * KI-Positionen mit Katalogartikel und Arbeitszeit. Ohne KI-Ergebnis entsteht ein leerer Entwurf.
     * Ist der Entwurf schon angelegt, bleibt er unverändert (idempotent).
     */
    @Transactional
    public OfferResponse entwurfAnlegen(String businessKey, AiAnalyzeResult kiErgebnis) {
        Offer offer = Offer.find("businessKey", businessKey)
                .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (offer == null) {
            throw new WebApplicationException("Angebot mit BusinessKey " + businessKey + " nicht gefunden", 404);
        }
        if (!Offer.STATUS_IN_BEARBEITUNG.equals(offer.status)) {
            return OfferResponse.fromEntity(offer);
        }
        offer.status = Offer.STATUS_ENTWURF;
        OfferStatusHistory history = new OfferStatusHistory();
        history.status = Offer.STATUS_ENTWURF;
        history.offer = offer;
        history.zeitpunkt = LocalDateTime.now();
        history.notiz = kiErgebnis != null
                ? "Positionen per KI vorgeschlagen (Process Engine)"
                : "Keine Positionen erkannt, Positionen manuell erfassen";
        offer.statusHistory.add(history);
        if (kiErgebnis != null) {
            uebernehmeKiPositionen(offer, kiErgebnis);
        }
        berechneGesamtpreis(offer);
        offer.persist();
        return OfferResponse.fromEntity(offer);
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
    public OfferResponse duplicateOffer(String businessKey, String handwerkerId) {
        Offer original = findOwnOfferOrThrow(businessKey, handwerkerId);

        Offer duplicate = new Offer();
        duplicate.businessKey = "angebot-" + UUID.randomUUID();
        duplicate.handwerkerId = handwerkerId;
        duplicate.sourceOfferBusinessKey = original.businessKey;
        duplicate.customerId = original.customerId;
        duplicate.title = duplicateTitle(original, handwerkerId);
        duplicate.status = Offer.STATUS_ENTWURF;

        for (OfferPosition originalPosition : original.positions) {
            OfferPosition position = new OfferPosition();
            position.offer = duplicate;
            position.type = originalPosition.type;
            position.katalogProduktId = originalPosition.katalogProduktId;
            position.hersteller = originalPosition.hersteller;
            position.bezeichnung = originalPosition.bezeichnung;
            position.beschreibung = originalPosition.beschreibung;
            position.menge = originalPosition.menge;
            position.einheit = originalPosition.einheit;
            position.einzelPreis = originalPosition.einzelPreis;
            if (position.einzelPreis == null
                    && originalPosition.positionsPreis != null
                    && originalPosition.menge != null
                    && originalPosition.menge.signum() > 0) {
                position.einzelPreis = originalPosition.positionsPreis
                        .divide(originalPosition.menge, 2, RoundingMode.HALF_UP);
            }
            position.positionsPreis = originalPosition.positionsPreis;
            position.reihenfolge = originalPosition.reihenfolge;
            position.discountRate = originalPosition.discountRate;
            duplicate.positions.add(position);
        }

        duplicate.setDiscount(original.discount());
        berechneGesamtpreis(duplicate);
        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = duplicate;
        history.status = Offer.STATUS_ENTWURF;
        history.notiz = "Als Entwurf aus Angebot " + original.businessKey + " übernommen";
        duplicate.statusHistory.add(history);

        duplicate.persist();
        return OfferResponse.fromEntity(duplicate);
    }

    private String duplicateTitle(Offer original, String handwerkerId) {
        String baseTitle = original.title == null ? "" : original.title.trim();
        baseTitle = baseTitle.replaceFirst(
                "(?:\\s+-\\s+Kopie(?:\\s*\\(\\d+\\))?|\\s+\\(Variante \\d+\\))+$", "");

        if (baseTitle.isBlank()) {
            baseTitle = "Angebot";
        }

        for (int version = 2; ; version++) {
            String title = baseTitle + " (Variante " + version + ")";
            if (Offer.find("handwerkerId = ?1 and title = ?2", handwerkerId, title).count() == 0) {
                return title;
            }
        }
    }


    @Transactional
    public OfferResponse updateDraftPositions(
            String businessKey,
            String handwerkerId,
            UpdateDraftPositionsRequest request) {

        Offer offer = findOwnOfferOrThrow(businessKey, handwerkerId, LockModeType.PESSIMISTIC_WRITE);

        if (!Offer.STATUS_ENTWURF.equals(offer.status)) {
            throw new jakarta.ws.rs.WebApplicationException(
                    "Positionen können hier nur im Entwurfsstatus geändert werden",
                    409);
        }

        var existing = new java.util.HashMap<Long, OfferPosition>();
        for (var position : offer.positions) existing.put(position.id, position);
        var usedIds = new java.util.HashSet<Long>();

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

            OfferPosition position;
            if (input.id() == null) {
                position = new OfferPosition();
                position.offer = offer;
            } else {
                position = existing.get(input.id());
                if (position == null || !usedIds.add(input.id())) {
                    throw new jakarta.ws.rs.BadRequestException("Unbekannte oder doppelte Positions-ID.");
                }
            }
            position.bezeichnung = input.bezeichnung().strip();
            position.menge = input.menge();
            position.einheit = input.einheit().strip();
            position.einzelPreis = unitPrice;
            position.positionsPreis = positionPrice;
            position.discountRate = input.discountRate();
            position.reihenfolge = index + 1;
            position.type = input.type() != null ? input.type()
                    : position.type != null ? position.type : OfferPositionType.OTHER;

            updatedPositions.add(position);
            total = total.add(positionPrice);
        }

        if (total.precision() > 15) {
            throw new jakarta.ws.rs.BadRequestException(
                    "Die Nettogesamtsumme ist zu groß");
        }

        offer.positions.clear();
        offer.positions.addAll(updatedPositions);
        if (request.discount() != null
                && updatedPositions.stream().anyMatch(position -> position.discountRate != null)) {
            throw new jakarta.ws.rs.BadRequestException(
                    "Bitte entweder einen Kategorienrabatt oder Positionsrabatte verwenden.");
        }
        offer.setDiscount(request.discount());
        if (offer.discount() != null && offer.positions.stream().noneMatch(p -> p.type == offer.discountTarget)) {
            throw new jakarta.ws.rs.BadRequestException("Für die gewählte Rabattkategorie ist keine Position vorhanden.");
        }
        berechneGesamtpreis(offer);

        offer.snapshot = null;
        return OfferResponse.fromEntity(offer);
    }

    @Transactional
    public OfferResponse updateDraftTitle(
            String businessKey,
            String handwerkerId,
            UpdateOfferTitleRequest request) {

        Offer offer = findOwnOfferOrThrow(businessKey, handwerkerId, LockModeType.PESSIMISTIC_WRITE);
        if (!Offer.STATUS_ENTWURF.equals(offer.status)) {
            throw new jakarta.ws.rs.WebApplicationException(
                    "Der Projektname kann nur im Entwurfsstatus geändert werden",
                    409);
        }

        String title = request.title().trim();
        offer.title = title.isEmpty() ? null : title;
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

        Offer offer = findOwnOfferOrThrow(businessKey, handwerkerId, LockModeType.PESSIMISTIC_WRITE);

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

        offer.snapshot = null;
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
    public OfferAcceptanceResponse acceptOrRejectOffer(
            String token, OfferAcceptanceRequest request) {
        if (token == null || token.isBlank()) {
            throw new WebApplicationException("Token darf nicht leer sein.", 400);
        }

        Offer offer = findOfferByCustomerToken(token);

        if (offer == null) {
            throw new WebApplicationException("Angebot nicht gefunden.", 404);
        }

        if (!Offer.STATUS_VERSENDET.equals(offer.status)) {
            throw new WebApplicationException(
                    "Dieses Angebot kann nicht mehr beantwortet werden.", 409);
        }

        String entscheidung = request.entscheidung;
        String newStatus = switch (entscheidung) {
            case "angenommen" -> Offer.STATUS_ANGENOMMEN;
            case "abgelehnt" -> Offer.STATUS_ABGELEHNT;
            case "aenderung_gewuenscht" -> Offer.STATUS_AENDERUNG_GEWUENSCHT;
            default -> throw new WebApplicationException("Ungültige Entscheidung.", 400);
        };

        String kommentar = request.kommentar == null ? "" : request.kommentar.strip();

        if (Offer.STATUS_ANGENOMMEN.equals(newStatus)) {
            ensureOfferNumber(offer);
        }

        offer.status = newStatus;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = offer;
        history.status = newStatus;
        history.zeitpunkt = LocalDateTime.now();
        history.notiz = switch (newStatus) {
            case Offer.STATUS_ANGENOMMEN -> "Vom Kunden angenommen";
            case Offer.STATUS_ABGELEHNT -> kommentar.isEmpty()
                    ? "Vom Kunden abgelehnt"
                    : "Kundenkommentar: " + kommentar;
            default -> "Kunde wünscht eine Änderung";
        };
        offer.statusHistory.add(history);

        if (Offer.STATUS_ANGENOMMEN.equals(newStatus)) {
            angebotAngenommenEvent.fire(
                    new OfferStatusPeEvents.AngebotAngenommen(offer.businessKey));
        } else if (Offer.STATUS_ABGELEHNT.equals(newStatus)) {
            angebotAbgelehntEvent.fire(
                    new OfferStatusPeEvents.AngebotAbgelehnt(offer.businessKey));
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
        Offer offer = Offer.find("businessKey", businessKey)
                .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (offer == null) {
            throw new WebApplicationException("Angebot mit BusinessKey " + businessKey + " nicht gefunden", 404);
        }

        if (!Offer.STATUS_VERSANDBEREIT.equals(offer.status)) {
            throw new WebApplicationException("Angebot befindet sich nicht im Status VERSANDBEREIT", 409);
        }

        snapshotCapture.capture(offer);
        ensureOfferNumber(offer);
        offer.status = Offer.STATUS_VERSENDET;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = offer;
        history.status = Offer.STATUS_VERSENDET;
        history.zeitpunkt = LocalDateTime.now();
        offer.statusHistory.add(history);

        offer.persist();
    }

    @Transactional
    public boolean confirmMailDispatch(
            String businessKey,
            String userId,
            String companyEmail,
            String companyPhoneNumber,
            String snapshotReference,
            boolean replaceOriginal,
            boolean externalShare) {
        Offer offer = findOwnOfferOrThrow(
                businessKey, userId, LockModeType.PESSIMISTIC_WRITE);

        if (offer.snapshot == null || snapshotReference == null
                || !snapshotReference.equals(offer.snapshot.reference())) {
            throw new WebApplicationException(
                    "Der vorbereitete Angebotsstand ist nicht mehr aktuell. Bitte das Angebot erneut prüfen.", 409);
        }

        if (Offer.STATUS_VERSENDET.equals(offer.status)) {
            return !replaceOriginal || replaceOriginalAfterDispatch(offer);
        }

        if (!Offer.STATUS_ENTWURF.equals(offer.status)
                && !Offer.STATUS_VERSANDBEREIT.equals(offer.status)) {
            throw new WebApplicationException(
                    "Dieses Angebot kann nicht als versendet bestätigt werden.", 409);
        }

        ensureOfferNumber(offer);
        offer.dispatchCompanyEmail = companyEmail;
        offer.dispatchCompanyPhone = companyPhoneNumber;
        offer.status = Offer.STATUS_VERSENDET;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = offer;
        history.status = Offer.STATUS_VERSENDET;
        history.zeitpunkt = LocalDateTime.now();
        history.notiz = externalShare ? OfferResponse.EXTERNAL_RELEASE_NOTE : "E-Mail-Versand bestätigt";
        offer.statusHistory.add(history);

        offer.persist();
        return !replaceOriginal || replaceOriginalAfterDispatch(offer);
    }

    private boolean replaceOriginalAfterDispatch(Offer replacement) {
        if (replacement.sourceOfferBusinessKey == null
                || replacement.businessKey.equals(replacement.sourceOfferBusinessKey)) {
            return false;
        }

        Offer original = Offer.find(
                        "businessKey = ?1 and handwerkerId = ?2",
                        replacement.sourceOfferBusinessKey, replacement.handwerkerId)
                .withLock(LockModeType.PESSIMISTIC_WRITE)
                .firstResult();

        if (original == null) {
            return false;
        }

        if (Offer.STATUS_ERSETZT.equals(original.status)) {
            return replacement.businessKey.equals(original.replacedByOfferBusinessKey);
        }

        if (!Offer.STATUS_VERSENDET.equals(original.status)
                && !Offer.STATUS_AENDERUNG_GEWUENSCHT.equals(original.status)) {
            return false;
        }

        original.status = Offer.STATUS_ERSETZT;
        original.replacedByOfferBusinessKey = replacement.businessKey;

        OfferStatusHistory history = new OfferStatusHistory();
        history.offer = original;
        history.status = Offer.STATUS_ERSETZT;
        history.zeitpunkt = LocalDateTime.now();
        history.notiz = "Durch Angebot " + replacement.angebotsnummer + " ersetzt";
        original.statusHistory.add(history);

        original.persist();
        return true;
    }


    @Transactional
    public MailDispatchPreparation reserveMailDispatchNumber(
            String businessKey, String userId, boolean replaceOriginal) {
        Offer offer = findOwnOfferOrThrow(
                businessKey, userId, LockModeType.PESSIMISTIC_WRITE);

        if (!Offer.STATUS_ENTWURF.equals(offer.status)
                && !Offer.STATUS_VERSANDBEREIT.equals(offer.status)) {
            throw new WebApplicationException(
                    "Dieses Angebot kann nicht für den Versand vorbereitet werden.", 409);
        }
        if (replaceOriginal) {
            Offer original = offer.sourceOfferBusinessKey == null ? null : Offer.find(
                    "businessKey = ?1 and handwerkerId = ?2",
                    offer.sourceOfferBusinessKey, userId).firstResult();

            if (original == null
                    || offer.businessKey.equals(original.businessKey)
                    || (!Offer.STATUS_VERSENDET.equals(original.status)
                        && !Offer.STATUS_AENDERUNG_GEWUENSCHT.equals(original.status))) {
                throw new WebApplicationException(
                        "Das Ursprungsangebot ist nicht mehr offen und kann nicht ersetzt werden.", 409);
            }
        }

        offer.snapshot = null;
        snapshotCapture.capture(offer);
        ensureOfferNumber(offer);
        if (offer.annahmeToken == null || offer.annahmeToken.isBlank()) {
            offer.annahmeToken = UUID.randomUUID().toString();
        }
        return new MailDispatchPreparation(offer.angebotsnummer, offer.snapshot, offer.annahmeToken);
    }


    public record MailDispatchPreparation(
            String offerNumber, OfferSnapshot snapshot, String annahmeToken) {}
        private void ensureOfferNumber(Offer offer) {
        if (offer.angebotsnummer == null || offer.angebotsnummer.isBlank()) {
            offer.angebotsnummer = offerNumberGenerator.nextNumber();
        }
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
                .reduce(BigDecimal.ZERO, BigDecimal::add).subtract(offer.discountAmount());
    }

    /**
     * Methode die überprüft, ob es das gewünschte Angebot gibt und der Aufrufer hierfür berechtigt ist
     * @param businessKey Attribut des Angebots zu Identifizierung eines Angebots
     * @param userId ID des Users aus dem JWT Token zur Überprüfung, ob der Nutzer das Angebot lesen darf
     * @return Angebot
     */

    public Offer findOwnOfferOrThrow(String businessKey, String userId) {
        return findOwnOfferOrThrow(businessKey, userId, LockModeType.NONE);
    }

    private Offer findOwnOfferOrThrow(
            String businessKey,
            String userId,
            LockModeType lockMode) {
        Offer offer = Offer.find("businessKey", businessKey)
                .withLock(lockMode)
                .firstResult();

        if (offer == null) {
            throw new NotFoundException(
                    "Angebot mit businessKey " + businessKey + " nicht gefunden.");
        }

        if (!Objects.equals(offer.handwerkerId, userId)) {
            throw new ForbiddenException(
                    "Du bist nicht berechtigt, dieses Angebot zu bearbeiten.");
        }

        return offer;
    }


    /**
     * Ändert den Status eines Angebots manuell durch den Handwerker.
     * Erlaubt für Entwürfe und versendete Angebote.
     * Als Ziel-Status sind nur ANGENOMMEN und ABGELEHNT erlaubt.
     * Die Process Engine wird nur bei zuvor versendeten Angeboten benachrichtigt.
     *
     * @param businessKey  Business-Key des Angebots
     * @param targetStatus Der neue Status (nur ANGENOMMEN oder ABGELEHNT erlaubt)
     * @param userId       ID des Handwerkers aus dem JWT
     */
        @Transactional
        public void updateOfferStatusManually(
                String businessKey,
                String targetStatus,
                String userId) {
            Offer offer = findOwnOfferOrThrow(
                    businessKey, userId, LockModeType.PESSIMISTIC_WRITE);

            boolean draft = Offer.STATUS_ENTWURF.equals(offer.status);
            boolean sent = Offer.STATUS_VERSENDET.equals(offer.status);
            boolean decided = Offer.STATUS_ANGENOMMEN.equals(offer.status)
                    || Offer.STATUS_ABGELEHNT.equals(offer.status);

            if (!draft && !sent && !decided) {
                throw new WebApplicationException(
                        "Der aktuelle Angebotsstatus erlaubt keine manuelle Entscheidung.",
                        409);
            }

            if (!Offer.STATUS_ANGENOMMEN.equals(targetStatus)
                    && !Offer.STATUS_ABGELEHNT.equals(targetStatus)) {
                throw new WebApplicationException(
                        "Nur ANGENOMMEN oder ABGELEHNT sind erlaubt.",
                        400);
            }

            if (targetStatus.equals(offer.status)) {
                return;
            }

            if (Offer.STATUS_ANGENOMMEN.equals(targetStatus)) {
                if (draft) snapshotCapture.capture(offer);
                ensureOfferNumber(offer);
            }

            offer.status = targetStatus;

            OfferStatusHistory history = new OfferStatusHistory();
            history.offer = offer;
            history.status = targetStatus;
            history.zeitpunkt = LocalDateTime.now();
            history.notiz = "Manuelle Änderung durch Handwerker";
            offer.statusHistory.add(history);

            offer.persist();

            // Versendet (BPMN 05) oder noch Entwurf (BPMN 02): die Engine erfährt die Entscheidung.
            // Ohne wartende Instanz (z. B. Kopie) sendet der ProcessEngineClient nichts.
            if (!sent && !draft) {
                return;
            }

            if (Offer.STATUS_ANGENOMMEN.equals(targetStatus)) {
                angebotAngenommenEvent.fire(
                        new OfferStatusPeEvents.AngebotAngenommen(offer.businessKey));
            } else {
                angebotAbgelehntEvent.fire(
                        new OfferStatusPeEvents.AngebotAbgelehnt(offer.businessKey));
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

        Offer offer = findOfferByCustomerToken(token);
        if (offer == null) {
            throw new WebApplicationException("Angebot mit Token nicht gefunden", 404);
        }

        // Wir erlauben das Abrufen immer (z.B. auch für die Vorschau),
        // solange der Token stimmt.

        return OfferResponse.fromEntity(offer);
    }
    private Offer findOfferByCustomerToken(String token) {
        int separator = token.lastIndexOf('~');
        String accessToken = separator < 0 ? token : token.substring(0, separator);
        Offer offer = Offer.find("annahmeToken", accessToken)
                .withLock(LockModeType.PESSIMISTIC_WRITE).firstResult();
        if (offer != null && separator < 0 && offer.snapshot != null
                && offer.snapshot.reference() != null) {
            throw new WebApplicationException("Der Kundenlink enthält keine Angebotsstand-Referenz.", 409);
        }
        if (offer != null && separator >= 0
                && (offer.snapshot == null
                    || !token.substring(separator + 1).equals(offer.snapshot.reference()))) {
            throw new WebApplicationException("Dieser Kundenlink gehört zu einem überholten Angebotsstand.", 409);
        }
        return offer;
    }

}
