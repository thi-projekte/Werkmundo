package de.werkmundo.offer.processengine;

import de.werkmundo.offer.processengine.dto.PeMessagePayload;
import io.quarkus.logging.Log;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.eclipse.microprofile.rest.client.inject.RestClient;
import jakarta.ws.rs.core.Response;

import java.util.List;
import java.util.Map;

import static java.lang.Thread.sleep;

/**
 * Client zur Kommunikation mit der Process Engine.
 */
@ApplicationScoped
public class ProcessEngineClient {

        @Inject
        @RestClient
        ProcessEngineRestClient client;

        @Inject
        @RestClient
        ProcessEngineExecutionRestClient executionClient;

        @Inject
        jakarta.ws.rs.core.HttpHeaders httpHeaders;

        /**
         * Im Direktmodus (AI_DIRECT_ENABLED=true) laeuft kein Angebot ueber die Process Engine.
         * Dann wird keine Nachricht gesendet, damit nichts ins Leere korreliert wird.
         */
        @ConfigProperty(name = "ai.direct.enabled", defaultValue = "false")
        boolean aiDirectEnabled;

        private String getActiveAuthHeader() {
                try {
                        return httpHeaders.getHeaderString(jakarta.ws.rs.core.HttpHeaders.AUTHORIZATION);
                } catch (Exception e) {
                        return null;
                }
        }

        /**
         * Methode, die für das Aufrufen des ProcessEngineRestClients zuständig ist und auch dessen Fehlerbehandlug übernimmt.
         *
         * @param payload Inhalt, der an die PE geschickt wird
         */
        public void sendMessage(PeMessagePayload payload) {
                sendMessage(null, payload);
        }

        /**
         * Methode, die für das Aufrufen des ProcessEngineRestClients mit manuellem Auth-Header zuständig ist.
         *
         * @param authHeader manueller Authorization-Header (z.B. Bearer Token)
         * @param payload Inhalt, der an die PE geschickt wird
         */
        public void sendMessage(String authHeader, PeMessagePayload payload) {
                if (aiDirectEnabled) {
                        Log.debugf("AI_DIRECT_ENABLED=true: PE-Nachricht %s fuer businessKey %s wird nicht gesendet.",
                                payload.messageName, payload.businessKey);
                        return;
                }
                Log.infof("Sende PE-Nachricht: messageName=%s, businessKey=%s", payload.messageName, payload.businessKey);
                try {
                        String auth = authHeader != null ? authHeader : getActiveAuthHeader();
                        Response response = client.sendMessage(auth, payload);

                        if (response.getStatus() >= 400) {
                                throw new ProcessEngineException(
                                        "PE antwortete mit Status " + response.getStatus());
                        }

                } catch (ProcessEngineException e) {
                        throw e;
                } catch (Exception e) {
                        throw new ProcessEngineException(
                                "Kommunikation mit der Process Engine failed",
                                e);
                }
        }

        /**
         * Sendet nur, wenn eine Ausführung mit diesem Business Key auf die Nachricht wartet.
         * So läuft keine Nachricht ins Leere (z. B. bei Kopien, Entwürfen ohne Prozess oder
         * erneutem Versand).
         */
        private void sendenWennWartet(PeMessagePayload payload) {
                if (aiDirectEnabled) {
                        Log.debugf("AI_DIRECT_ENABLED=true: PE-Nachricht %s fuer businessKey %s wird nicht gesendet.",
                                payload.messageName, payload.businessKey);
                        return;
                }
                if (!wartet(payload.businessKey, payload.messageName)) {
                        Log.infof("Keine Prozessinstanz wartet auf %s (businessKey=%s), Nachricht wird nicht gesendet.",
                                payload.messageName, payload.businessKey);
                        return;
                }
                sendMessage(payload);
        }

        private boolean wartet(String businessKey, String messageName) {
                try {
                        List<Map<String, Object>> ausfuehrungen =
                                executionClient.wartendeAusfuehrungen(businessKey, messageName);
                        return ausfuehrungen != null && !ausfuehrungen.isEmpty();
                } catch (Exception e) {
                        throw new ProcessEngineException("Process Engine nicht erreichbar", e);
                }
        }

        /** Längste Zeichenkette, die die Engine als Typ {@code String} speichert (Spalte TEXT_). */
        static final int MAX_STRING_VARIABLE_LENGTH = 4000;

        /**
         * Text als Prozessvariable. Bis {@value #MAX_STRING_VARIABLE_LENGTH} Zeichen als {@code String};
         * längere Texte (z. B. Aufnahmen ab etwa 4–5 Minuten) lehnt die Engine als {@code String} ab.
         * Sie gehen deshalb als {@code Object} vom Typ {@code java.lang.String} (JSON) an die Engine und
         * liegen dort ohne Längengrenze; {@code execution.getVariable(...)} liefert im BPMN denselben String.
         */
        static Map<String, Object> textVariable(String text) {
                if (text == null || text.length() <= MAX_STRING_VARIABLE_LENGTH) {
                        Map<String, Object> variable = new java.util.HashMap<>();
                        variable.put("value", text);
                        variable.put("type", "String");
                        return variable;
                }
                String serialisiert = "\"" + new String(
                                com.fasterxml.jackson.core.io.JsonStringEncoder.getInstance().quoteAsString(text)) + "\"";
                return Map.of(
                                "value", serialisiert,
                                "type", "Object",
                                "valueInfo", Map.of(
                                                "objectTypeName", "java.lang.String",
                                                "serializationDataFormat", "application/json"));
        }

        /**
         * Übermittelt die Angebotsdaten sowie den Business Key an die Process Engine.
         *
         * @param businessKey     eindeutiger Business-Key des Angebots
         * @param customerId      ID des zugehörigen Kunden
         * @param handwerkerId    ID des erstellenden Handwerkers
         * @param sprachschnipsel erfasster Sprachschnipsel zur Anfrage
         * @param vorlage         optionale Angebotsvorlage
         */
        public void sendAngebotPayload(String businessKey, String customerId, String handwerkerId, String sprachschnipsel, Object vorlage) {

                Map<String, Object> customerIdMap = Map.of(
                                "value", customerId,
                                "type", "String");

                Map<String, Object> handwerkerdaten = Map.of(
                                "value", handwerkerId,
                                "type", "String");

                Map<String, Object> sprachschnipselMap = textVariable(sprachschnipsel);

                Map<String, Object> vorlageMap = new java.util.HashMap<>();
                vorlageMap.put("value", vorlage);
                vorlageMap.put("type", "Json");

                Map<String, Object> processVariables = Map.of(
                                "customerId", customerIdMap,
                                "handwerkerId", handwerkerdaten,
                                "sprachschnipsel", sprachschnipselMap,
                                "vorlage", vorlageMap);

                PeMessagePayload payload = new PeMessagePayload(
                        "angebotPayload",
                        businessKey,
                        processVariables,
                        false
                );

                sendMessage(payload);
        }

        /**
         * Korreliert die Nachricht "angebotAngenommen" zurück an die Process Engine.
         * Wird aufgerufen, wenn der Kunde das Angebot angenommen hat.
         * Die PE setzt den Prozess fort und ruft die Rechnungserstellung auf.
         *
         * @param businessKey businessKey des Angebots
         */
        public void sendAngebotAngenommen(String businessKey) {

                PeMessagePayload payload = new PeMessagePayload(
                        "angebotAngenommen",
                        businessKey,
                        Map.of(),
                        false
                );

                sendenWennWartet(payload);
        }

        /**
         * Korreliert die Nachricht "angebotAbgelehnt" zurück an die Process Engine.
         * Wird aufgerufen, wenn der Kunde das Angebot abgelehnt hat.
         * Die PE beendet den Prozess.
         *
         * @param businessKey businessKey des Angebots
         */
        public void sendAngebotAbgelehnt(String businessKey) {

                PeMessagePayload payload = new PeMessagePayload(
                        "angebotAbgelehnt",
                        businessKey,
                        Map.of(),
                        false
                );

                sendenWennWartet(payload);
        }

        /**
         * Korreliert das Ergebnis der Angebotsentwurfspruefung (BPMN 02, Empfangsaufgabe
         * "Angebotsentwurf pruefen").
         *
         * @param businessKey           businessKey des Angebots
         * @param angebotspruefergebnis BESTAETIGT, VERWORFEN oder GESPEICHERT
         */
        public void sendAngebotspruefergebnis(String businessKey, String angebotspruefergebnis) {
                sendenWennWartet(new PeMessagePayload(
                        "angebotspruefergebnisEingegangen",
                        businessKey,
                        Map.of("angebotspruefergebnis", Map.of("value", angebotspruefergebnis, "type", "String")),
                        false
                ));
        }

        /**
         * Korreliert den Auftragsabschluss (BPMN 06, Empfangsaufgabe "Auftragsabschluss empfangen").
         *
         * @param businessKey businessKey des Angebots
         */
        public void sendAuftragsabschluss(String businessKey) {
                sendenWennWartet(new PeMessagePayload("auftragsabschlussEingegangen", businessKey, Map.of(), false));
        }

        /**
         * Korreliert das Ergebnis der Rechnungsprüfung (BPMN 06, Empfangsaufgabe
         * "Rechnungsentwurf prüfen"). Gesendet beim Versand der Rechnung ({@code mark-sent}).
         *
         * @param businessKey            businessKey des Angebots (nicht die Rechnungs-ID)
         * @param rechnungspruefergebnis BESTAETIGT
         * @param rechnungsnummer        vergebene Rechnungsnummer, geht per camunda:out an 01
         */
        public void sendRechnungspruefergebnis(String businessKey, String rechnungspruefergebnis,
                                               String rechnungsnummer) {
                Map<String, Object> variablen = new java.util.HashMap<>();
                variablen.put("rechnungspruefergebnis", Map.of("value", rechnungspruefergebnis, "type", "String"));
                Map<String, Object> nummer = new java.util.HashMap<>();
                nummer.put("value", rechnungsnummer);
                nummer.put("type", "String");
                variablen.put("rechnungsnummer", nummer);
                sendenWennWartet(new PeMessagePayload(
                        "rechnungspruefergebnisEingegangen", businessKey, variablen, false));
        }
}
