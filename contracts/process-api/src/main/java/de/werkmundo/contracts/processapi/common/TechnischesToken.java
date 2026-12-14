package de.werkmundo.contracts.processapi.common;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Holt ein technisches Keycloak-Token (Grant {@code client_credentials}) fuer die Aufrufe an
 * offer-, invoice- und ai-service. Abschaltbar mit {@code PROCESS_API_TECHNICAL_TOKEN_ENABLED=false};
 * dann wird ohne {@code Authorization}-Header weitergeleitet.
 */
@ApplicationScoped
public class TechnischesToken {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Inject
    ObjectMapper objectMapper;

    @ConfigProperty(name = "process-api.technical-token.enabled")
    boolean enabled;

    @ConfigProperty(name = "process-api.technical-token.token-url")
    String tokenUrl;

    @ConfigProperty(name = "process-api.technical-token.client-id")
    String clientId;

    @ConfigProperty(name = "process-api.technical-token.client-secret")
    Optional<String> clientSecret;

    private String token;
    private Instant gueltigBis = Instant.EPOCH;

    /** @return {@code Bearer …} oder leer, wenn das technische Token abgeschaltet ist */
    public synchronized Optional<String> authorizationHeader() {
        if (!enabled) {
            return Optional.empty();
        }
        if (token == null || Instant.now().isAfter(gueltigBis)) {
            holen();
        }
        return Optional.of("Bearer " + token);
    }

    private void holen() {
        String secret = clientSecret.orElse("");
        if (secret.isBlank()) {
            throw ProcessApiException.tokenFehler(
                    "PROCESS_API_TECHNICAL_TOKEN_ENABLED=true, aber PROCESS_API_OIDC_CLIENT_SECRET fehlt.");
        }
        String form = "grant_type=client_credentials"
                + "&client_id=" + URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + "&client_secret=" + URLEncoder.encode(secret, StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create(tokenUrl))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw ProcessApiException.tokenFehler("Keycloak antwortet mit HTTP " + response.statusCode());
            }
            JsonNode json = objectMapper.readTree(response.body());
            token = json.path("access_token").asText();
            long laufzeit = json.path("expires_in").asLong(60);
            // 30 Sekunden Puffer, damit kein Token kurz vor Ablauf verschickt wird
            gueltigBis = Instant.now().plusSeconds(Math.max(laufzeit - 30, 5));
        } catch (IOException e) {
            throw ProcessApiException.tokenFehler("Keycloak nicht erreichbar: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw ProcessApiException.tokenFehler("Unterbrochen beim Holen des Tokens.");
        }
    }
}
