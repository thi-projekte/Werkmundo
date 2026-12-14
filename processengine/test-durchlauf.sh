#!/usr/bin/env bash
# =============================================================================
# Spielt einen kompletten Durchlauf 01 → 06 gegen die LOKALE Process Engine (Stub-Modus).
# Für den Live-Server: echter Durchlauf über die App, siehe processengine/TESTANLEITUNG.md.
#
# Das Skript sendet die Nachrichten, die sonst offer-service, ai-service und das
# Frontend senden, selbst: gleicher messageName, gleiche Variablen wie im Code.
# Die Service-Tasks laufen echt über den http-connector zur process-api
# (offer-/invoice-service dort standardmäßig im Stub-Modus).
#
# Voraussetzung: ./scripts/start-local.sh --with-pe
# Aufruf:        ./processengine/test-durchlauf.sh
#   ENGINE_URL=http://localhost:8085/engine-rest   Engine-REST (Standard)
#   TIMEOUT=90                                     Sekunden Wartezeit je Schritt
# =============================================================================
set -euo pipefail

ENGINE="${ENGINE_URL:-http://localhost:8085/engine-rest}"
TIMEOUT="${TIMEOUT:-90}"
BK="angebot-test-$(date +%s)"

schritt() { printf '\n▶ %s\n' "$*"; }
fehler() { printf '✖ %s\n' "$*" >&2; printf '  Cockpit: http://localhost:8085/camunda/app/cockpit/ · Incidents: curl %s/incident\n' "$ENGINE" >&2; exit 1; }

# wartet, bis eine Ausführung mit dieser Nachricht (Business Key) wartet; gibt 0/1 zurück
wartet_auf() {
  local antwort
  antwort="$(curl -s "$ENGINE/execution?businessKey=$BK&messageEventSubscriptionName=$1")"
  [ -n "$antwort" ] && [ "$antwort" != "[]" ]
}

warten() {
  local name="$1" i
  for ((i = 0; i < TIMEOUT; i++)); do
    wartet_auf "$name" && return 0
    sleep 1
  done
  fehler "Nach ${TIMEOUT}s wartet kein Knoten auf $name."
}

# nachricht <messageName> [processVariables-JSON]
nachricht() {
  local variablen="${2:-}"
  [ -n "$variablen" ] || variablen='{}'
  local code
  code="$(curl -s -o /tmp/wm-nachricht.txt -w '%{http_code}' -X POST "$ENGINE/message" \
    -H 'Content-Type: application/json' \
    -d "{\"messageName\":\"$1\",\"businessKey\":\"$BK\",\"processVariables\":$variablen}")"
  [ "$code" = "204" ] || [ "$code" = "200" ] || fehler "Nachricht $1: HTTP $code $(cat /tmp/wm-nachricht.txt)"
  echo "  ✔ $1 korreliert"
}

curl -s -o /dev/null "$ENGINE/engine" || fehler "Engine unter $ENGINE nicht erreichbar."
echo "Business Key: $BK"

schritt "01 Start: angebotPayload (wie offer-service ProcessEngineClient.sendAngebotPayload)"
nachricht angebotPayload '{
  "customerId": {"value": "kunde-1", "type": "String"},
  "handwerkerId": {"value": "handwerker-1", "type": "String"},
  "sprachschnipsel": {"value": "Zwei Steckdosen im Wohnzimmer tauschen, ca. 1,5 Stunden", "type": "String"},
  "vorlage": {"value": null, "type": "Json"}}'

schritt "03 Positionsermittlung: ai-service antwortet (sonst simuliert das Skript die Antwort nach 20s)"
for ((i = 0; i < TIMEOUT; i++)); do
  wartet_auf angebotspruefergebnisEingegangen && break
  if [ "$i" -ge 20 ] && wartet_auf angebotspositionenEingegangen; then
    echo "  ai-service hat nicht geantwortet, sende angebotspositionenEingegangen selbst"
    nachricht angebotspositionenEingegangen '{
      "positionsermittlungErfolgreich": {"value": true, "type": "Boolean"},
      "angebotspositionen": {"type": "String", "value": "{\"strukturierteAngebotspositionen\":{\"leistungen\":[],\"material\":[{\"bezeichnung\":\"Steckdose\",\"beschreibung\":null,\"menge\":2,\"einheit\":\"Stück\",\"katalogProduktId\":null}],\"notizen\":[]},\"korrekturvorschlaege\":[],\"geschaetzteArbeitsdauerStunden\":1.5,\"arbeitszeiten\":[]}"}}'
  fi
  sleep 1
done

schritt "02 Angebotsentwurf prüfen: Handwerker versendet das Angebot (wie POST /offers/{businessKey}/mail-dispatch-confirmation)"
warten angebotspruefergebnisEingegangen
nachricht angebotspruefergebnisEingegangen '{"angebotspruefergebnis": {"value": "BESTAETIGT", "type": "String"}}'

schritt "04 Dokumentenversand läuft, 05 wartet auf die Kundenentscheidung (wie OfferStatusPeEventHandler)"
warten angebotAngenommen
nachricht angebotAngenommen

schritt "06 Auftragsabschluss: Handwerker legt die Rechnung an (wie POST /rechnungen)"
warten auftragsabschlussEingegangen
nachricht auftragsabschlussEingegangen

schritt "06 Rechnungsentwurf prüfen: Handwerker versendet die Rechnung (wie POST /rechnungen/{id}/mark-sent)"
warten rechnungspruefergebnisEingegangen
nachricht rechnungspruefergebnisEingegangen '{"rechnungspruefergebnis": {"value": "BESTAETIGT", "type": "String"},
  "rechnungsnummer": {"value": "RE-TEST-001", "type": "String"}}'

schritt "Ende: Angebotsabwicklung muss beendet sein"
for ((i = 0; i < TIMEOUT; i++)); do
  beendet="$(curl -s "$ENGINE/history/process-instance?processInstanceBusinessKey=$BK&processDefinitionKey=angebotsabwicklung&finished=true")"
  if [ -n "$beendet" ] && [ "$beendet" != "[]" ]; then
    id="$(printf '%s' "$beendet" | grep -o '"id":"[^"]*"' | head -1 | cut -d'"' -f4)"
    nummer="$(curl -s "$ENGINE/history/variable-instance?processInstanceId=$id&variableName=rechnungsnummer" \
      | grep -o '"value":"[^"]*"' | head -1 | cut -d'"' -f4)"
    echo "  ✔ Rechnung gestellt, rechnungsnummer = ${nummer:-?}"
    echo
    echo "Durchlauf erfolgreich. Verlauf: CIB seven Webclient → History, Business Key $BK"
    exit 0
  fi
  sleep 1
done
fehler "Angebotsabwicklung ist nach ${TIMEOUT}s nicht beendet."
