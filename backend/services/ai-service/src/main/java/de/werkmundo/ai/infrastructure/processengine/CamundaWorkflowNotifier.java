package de.werkmundo.ai.infrastructure.processengine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import de.werkmundo.ai.application.port.WorkflowNotifier;
import de.werkmundo.ai.domain.ErgebnisKi;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import org.jboss.logging.Logger;

/**
 * {@link WorkflowNotifier} fuer die Process Engine (CIB seven / Camunda 7 REST-API).
 *
 * <p>Serialisiert das {@link ErgebnisKi} und korreliert es als Message
 * {@code angebotspositionenEingegangen} (BPMN-Modell 03, Receive Task "Angebotspositionen
 * empfangen") per {@code businessKey}. Variablen: {@code angebotspositionen} (JSON-String),
 * {@code positionsermittlungErfolgreich} (Boolean) und zur Abwaertskompatibilitaet
 * {@code ergebnisKI}. Der Message-Name ist ueber {@code ai.processengine.message-name}
 * konfigurierbar.
 *
 * <p><b>Retry bei HTTP 400:</b> Die Engine legt die Message-Subscription erst an, nachdem sie
 * unsere 202-Antwort verarbeitet hat. Ist das Ergebnis sehr schnell fertig (z.B. Stub ohne
 * API-Key), kann die Message zu frueh kommen. Deshalb wird HTTP 400 einige Male mit kurzer
 * Wartezeit wiederholt ({@code ai.processengine.correlation.max-attempts} / {@code .wait-ms}).
 * Ebenso Netzwerkfehler und HTTP 502/503/504 (Engine startet neu); HTTP 500 dagegen nicht.
 */
@ApplicationScoped
public class CamundaWorkflowNotifier implements WorkflowNotifier {

    private static final Logger LOG = Logger.getLogger(CamundaWorkflowNotifier.class);

    private final CamundaMessageClient client;
    private final ObjectMapper objectMapper;
    private final int maxAttempts;
    private final long waitMs;
    private final String messageName;

    /** Konstruktor fuer Tests: Message-Name wie im BPMN-Modell 03. */
    public CamundaWorkflowNotifier(CamundaMessageClient client, ObjectMapper objectMapper,
                                   int maxAttempts, long waitMs) {
        this(client, objectMapper, maxAttempts, waitMs, WorkflowMessageNames.ANGEBOTSPOSITIONEN_MESSAGE);
    }

    @Inject
    public CamundaWorkflowNotifier(@RestClient CamundaMessageClient client,
                                   ObjectMapper objectMapper,
                                   @ConfigProperty(name = "ai.processengine.correlation.max-attempts", defaultValue = "5")
                                   int maxAttempts,
                                   @ConfigProperty(name = "ai.processengine.correlation.wait-ms", defaultValue = "1000")
                                   long waitMs,
                                   @ConfigProperty(name = "ai.processengine.message-name",
                                           defaultValue = WorkflowMessageNames.ANGEBOTSPOSITIONEN_MESSAGE)
                                   String messageName) {
        this.client = client;
        this.messageName = messageName;
        this.objectMapper = objectMapper;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.waitMs = waitMs;
    }

    @Override
    public void sendeErgebnis(String businessKey, ErgebnisKi ergebnis) {
        boolean erfolgreich = hatPositionen(ergebnis);
        sende(CamundaCorrelationRequest.angebotspositionen(messageName, businessKey, toJson(ergebnis), erfolgreich));
    }

    @Override
    public void sendeFehlschlag(String businessKey, String grund) {
        LOG.warnf("Positionsermittlung fehlgeschlagen (businessKey=%s): %s", businessKey, grund);
        sende(CamundaCorrelationRequest.angebotspositionen(messageName, businessKey, null, false));
    }

    /** Erfolgreich = mindestens eine Leistung, ein Material oder eine Arbeitszeit erkannt. */
    static boolean hatPositionen(ErgebnisKi ergebnis) {
        if (ergebnis == null) {
            return false;
        }
        boolean positionen = ergebnis.strukturierteAngebotspositionen() != null
                && (!ergebnis.strukturierteAngebotspositionen().leistungen().isEmpty()
                || !ergebnis.strukturierteAngebotspositionen().material().isEmpty());
        return positionen || !ergebnis.arbeitszeiten().isEmpty()
                || ergebnis.geschaetzteArbeitsdauerStunden() != null;
    }

    private void sende(CamundaCorrelationRequest request) {
        String businessKey = request.businessKey();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            int status;
            try {
                status = correlate(request);
            } catch (IllegalStateException nichtErreichbar) {
                // Engine startet gerade neu o.ae.: das fertige KI-Ergebnis nicht sofort verwerfen.
                if (attempt < maxAttempts) {
                    LOG.warnf("%s (businessKey=%s, Versuch %d/%d) - neuer Versuch.",
                            nichtErreichbar.getMessage(), businessKey, attempt, maxAttempts);
                    pause();
                    continue;
                }
                throw nichtErreichbar;
            }
            if (status < 400) {
                LOG.infof("%s an Process Engine korreliert (businessKey=%s, HTTP %d).",
                        request.messageName(), businessKey, status);
                return;
            }
            if ((status == 400 || isGatewayFehler(status)) && attempt < maxAttempts) {
                LOG.infof("Process Engine nimmt %s noch nicht an (HTTP %d, businessKey=%s, Versuch %d/%d).",
                        request.messageName(), status, businessKey, attempt, maxAttempts);
                pause();
                continue;
            }
            throw new IllegalStateException("Process Engine hat " + request.messageName() + " abgelehnt: HTTP "
                    + status + " (businessKey=" + businessKey + ")");
        }
    }

    /** Proxy/Gateway meldet die Engine voruebergehend nicht erreichbar. */
    private static boolean isGatewayFehler(int status) {
        return status == 502 || status == 503 || status == 504;
    }

    private int correlate(CamundaCorrelationRequest request) {
        try (Response response = client.correlate(request)) {
            return response.getStatus();
        } catch (WebApplicationException e) {
            return e.getResponse() != null ? e.getResponse().getStatus() : 500;
        } catch (ProcessingException e) {
            throw new IllegalStateException("Process Engine nicht erreichbar (CAMUNDA_ENGINE_URL pruefen): "
                    + e.getMessage(), e);
        }
    }

    private String toJson(ErgebnisKi ergebnis) {
        try {
            return objectMapper.writeValueAsString(ergebnis);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("KI-Ergebnis konnte nicht serialisiert werden.", e);
        }
    }

    private void pause() {
        try {
            Thread.sleep(waitMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Unterbrochen beim Warten auf die Process Engine.", e);
        }
    }
}
