package de.werkmundo.contracts.processapi.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Leitet einen Aufruf aus BPMN an einen Backend-Service weiter. Kennt nur URL, Stub-Schalter
 * und das technische Token, keine Fachlogik.
 */
@ApplicationScoped
public class BackendClient {

    private static final Logger LOG = Logger.getLogger(BackendClient.class);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Inject
    ObjectMapper objectMapper;

    @Inject
    TechnischesToken technischesToken;

    @ConfigProperty(name = "process-api.ai-service.url")
    String aiServiceUrl;
    @ConfigProperty(name = "process-api.ai-service.stub")
    boolean aiServiceStub;

    @ConfigProperty(name = "process-api.offer-service.url")
    String offerServiceUrl;
    @ConfigProperty(name = "process-api.offer-service.stub")
    boolean offerServiceStub;

    @ConfigProperty(name = "process-api.invoice-service.url")
    String invoiceServiceUrl;
    @ConfigProperty(name = "process-api.invoice-service.stub")
    boolean invoiceServiceStub;

    @ConfigProperty(name = "process-api.backend.timeout-seconds")
    int timeoutSeconds;

    /** {@code true}: Aufrufe an diesen Service werden nicht weitergeleitet (lokaler Test ohne Token). */
    public boolean istStub(Backend backend) {
        return switch (backend) {
            case AI_SERVICE -> aiServiceStub;
            case OFFER_SERVICE -> offerServiceStub;
            case INVOICE_SERVICE -> invoiceServiceStub;
        };
    }

    public BackendAntwort post(Backend backend, String pfad, Object body, Map<String, String> header) {
        return senden(backend, "POST", pfad, body, header);
    }

    public BackendAntwort get(Backend backend, String pfad, Map<String, String> header) {
        return senden(backend, "GET", pfad, null, header);
    }

    public BackendAntwort delete(Backend backend, String pfad, Map<String, String> header) {
        return senden(backend, "DELETE", pfad, null, header);
    }

    /** Kodiert einen Wert als Pfadsegment (z.B. den Business Key). */
    public static String segment(String wert) {
        return URLEncoder.encode(wert, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private BackendAntwort senden(Backend backend, String methode, String pfad, Object body,
                                  Map<String, String> header) {
        URI uri = URI.create(basisUrl(backend) + pfad);
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Accept", "application/json");
        header.forEach(request::header);
        technischesToken.authorizationHeader().ifPresent(token -> request.header("Authorization", token));

        if (body != null) {
            request.header("Content-Type", "application/json");
            request.method(methode, HttpRequest.BodyPublishers.ofString(json(body)));
        } else {
            request.method(methode, HttpRequest.BodyPublishers.noBody());
        }

        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            LOG.infof("process-api -> %s %s %s: HTTP %d", backend.serviceName(), methode, pfad,
                    response.statusCode());
            return new BackendAntwort(backend, response.statusCode(), response.body());
        } catch (IOException e) {
            throw ProcessApiException.nichtErreichbar(backend, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ProcessApiException.nichtErreichbar(backend, e);
        }
    }

    private String basisUrl(Backend backend) {
        String url = switch (backend) {
            case AI_SERVICE -> aiServiceUrl;
            case OFFER_SERVICE -> offerServiceUrl;
            case INVOICE_SERVICE -> invoiceServiceUrl;
        };
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private String json(Object body) {
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw ProcessApiException.ungueltig("Request-Body nicht serialisierbar: " + e.getOriginalMessage());
        }
    }
}
