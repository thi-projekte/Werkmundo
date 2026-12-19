# Service Contract: BPMN ↔ process-api ↔ Backend

Stand: 10.12.2026, Branch `feature/bpmn-to-backend-integration`.
Gilt für `processengine/bpmn/01…06_*FINAL.bpmn` (versionTag 6.0), `contracts/process-api` und die
Nachrichten-Sender in offer-service und ai-service. Grundlage für die Namen sind die
Übergabedokumente des Auftraggeberteams und des AI-Service und der Code auf `main`.
Das Frontend bleibt unverändert.

## 1. Prinzip

```mermaid
flowchart LR
    F["Frontend (unverändert)"] -- "Aktion wie bisher" --> O
    subgraph Engine["CIB seven"]
        T["Service-/Send-Task<br/>http-connector"]
        R["Empfangsaufgabe /<br/>Message-Event"]
    end
    subgraph API["contracts/process-api"]
        W["REST je BPMN-Schritt"]
    end
    subgraph Backend
        O["offer-service"]
        A["ai-service"]
        I["invoice-service"]
    end
    T -- "1 POST JSON" --> W
    W -- "2 weiterleiten (technisches Token)" --> O & A & I
    W -- "3 nur HTTP-Status" --> T
    O -- "4 POST /engine-rest/message" --> R
    A -- "4 POST /engine-rest/message" --> R
```

Die Engine orchestriert: Sie ruft für jeden Schritt über die process-api den Service auf, der die Arbeit
macht. Die process-api antwortet nur mit dem HTTP-Status (2xx = Token läuft weiter). Alles, was Handwerker
oder Kunde in der App tun, meldet der offer-service per Nachricht an die Engine.

### 1.1 Statuscode oder Nachricht?

| BPMN-Schritt | Rückweg | Begründung |
|---|---|---|
| 01 Löschen, 02 Entwurf erstellen / leer erstellen, 04 Senden, 05 Erinnerung, 05 abgelaufen, 06 Rechnungsentwurf | **HTTP-Status** | Der Service arbeitet sofort, der nächste Schritt braucht keine Daten. |
| 03 Auftrag zur Positionsermittlung | **Nachricht** `angebotspositionenEingegangen` | Die KI braucht bis ca. 42 s. Die process-api antwortet 202, der ai-service korreliert das Ergebnis. |
| Start, Angebot versendet, ✓/✗, Kundenentscheidung, Rechnung angelegt, Rechnung versendet | **Nachricht** | Kein Engine-Aufruf löst das aus, sondern eine Aktion in der App. |

Daten, die der nächste Schritt braucht, kommen mit der Nachricht (z. B. `rechnungsnummer`).

**Keine Nachricht ins Leere:** Der offer-service fragt vor dem Senden die Engine
(`GET /engine-rest/execution?businessKey=…&messageEventSubscriptionName=…`). Wartet keine Instanz
(Kopie, „Ohne Kunde als Entwurf speichern“, erneuter Versand, `AI_DIRECT_ENABLED=true`), sendet er
nicht und schreibt das ins Log. Ausnahme ist `angebotPayload`, die startet ja erst eine Instanz.
Entfernt wurden `angebotsentwurf` und `rechnungsentwurf`, weil sie im BPMN keinen Empfänger hatten.

## 2. Namen (Label-Matching)

Die Namen im Code sind führend.

| BPMN | aus dem Code | früher in BPMN Final |
|---|---|---|
| Business Key | `Offer.businessKey` (`angebot-<UUID>`) | Variable `angebotId` |
| `customerId` | `angebotPayload` / `Offer.customerId` | `kundeId` |
| `handwerkerId` | `angebotPayload` / `Offer.handwerkerId` | `handwerkerId` |
| `sprachschnipsel`, `vorlage` | `angebotPayload`, `AiAnalysisRequest` | `spracheingabeId` |
| `angebotspositionen`, `positionsermittlungErfolgreich` | ai-service `CamundaCorrelationRequest` | gleich |
| `documentType` = `OFFER` \| `INVOICE` | Enum `DocumentType` im invoice-service | `dokumentart`, `dokumentId` |
| `rechnungsnummer` | `InvoiceResponse.rechnungsnummer` | `rechnungId` |
| Nachrichten `angebotPayload`, `angebotAngenommen`, `angebotAbgelehnt` | `ProcessEngineClient` | `spracheingabeEingegangen`, `kundenentscheidungEingegangen` |

Den Business Key liest jedes Skript mit `execution.getProcessBusinessKey()`; jede Call Activity reicht ihn mit
`<camunda:in businessKey="#{execution.processBusinessKey}"/>` weiter. Die JS-Objekte in den Skripten heißen
wie die Records der process-api (`positionsermittlungRequest` ↔ `PositionsermittlungRequest`).

## 3. Frontend-Aktion → Nachricht an die Engine

| In der App | Endpunkt (unverändert) | Nachricht (gesendet vom offer-service) | wartender Knoten |
|---|---|---|---|
| Angebot per Sprache erstellen | `POST /offers` | `angebotPayload`: customerId, handwerkerId, sprachschnipsel, vorlage | 01 Start |
| – (ai-service fertig) | – | `angebotspositionenEingegangen`: positionsermittlungErfolgreich, angebotspositionen (vom ai-service) | 03 „Angebotspositionen empfangen“ |
| Angebot versenden | `POST /offers/{bk}/mail-dispatch-confirmation` | `angebotspruefergebnisEingegangen`: angebotspruefergebnis = BESTAETIGT | 02 „Angebotsentwurf prüfen“ |
| ✓ / ✗ in der Angebotsliste | `PUT /offers/{bk}/status` | `angebotAngenommen` / `angebotAbgelehnt` (jetzt auch beim Entwurf) | 02 Boundary-Events bzw. 05 Subprozess |
| Kunde nimmt an / lehnt ab | `POST /angebote/annahme/{token}` | `angebotAngenommen` / `angebotAbgelehnt` | 05 „Kundenentscheidung empfangen“ |
| Rechnung erstellen | `POST /rechnungen` | `auftragsabschlussEingegangen` | 06 „Auftragsabschluss empfangen“ |
| Rechnung versenden | `POST /rechnungen/{id}/mark-sent` | `rechnungspruefergebnisEingegangen`: rechnungspruefergebnis = BESTAETIGT, rechnungsnummer | 06 „Rechnungsentwurf prüfen“ |

„Abbrechen“ (nur ein Link) und „Entwurf speichern“ (`PUT …/draft-positions`) ändern nichts am Prozess.

**Angebot erstellen im Prozessmodus:** `POST /offers` legt das Angebot an (Status IN_BEARBEITUNG), startet
01 und wartet bis zu 50 s (`PE_ENTWURF_WARTEZEIT_SEKUNDEN`). Ruft die Engine in 02 „Angebotsentwurf
erstellen“ den offer-service auf, übergibt dieser das KI-Ergebnis an den wartenden Request. Der legt den
Entwurf mit dem Token des Handwerkers an (Stundensatz, Katalogpreise) und antwortet dem Frontend wie bisher
mit Status ENTWURF. Wartet kein Request mehr, legt der Engine-Aufruf den Entwurf selbst an.

## 4. process-api: Endpunkte je BPMN-Schritt

Im Docker-Netz `http://process-api:8080` (live per Alias auf `werkmundo-process-api`), lokal
`http://localhost:8088` (Swagger `/q/swagger-ui`). Alle Endpunkte: `POST`, JSON, Pflichtfeld `businessKey`.
Weiterleitungen mit technischem Token (Keycloak-Client `process-api`, Realm-Rolle `process-engine`) und Header
`X-Handwerker-Id`.

| BPMN-Schritt | Endpunkt | Request | Weiterleitung | Antwort |
|---|---|---|---|---|
| 01 Angebotsentwurf löschen | `/process-api/angebote/loeschen` | businessKey, handwerkerId | offer `DELETE /api/offers/{bk}` | 204 |
| 02 Angebotsentwurf erstellen | `/process-api/angebote/angebotsentwurf` | businessKey, handwerkerId, angebotspositionen | offer `POST /angebote/{bk}/entwurf` (**neu**) | 204 |
| 02 Leeren Angebotsentwurf erstellen | `/process-api/angebote/leerer-angebotsentwurf` | businessKey, handwerkerId | offer `POST /angebote/{bk}/entwurf` ohne Positionen | 204 |
| 03 Auftrag zur Positionsermittlung senden | `/process-api/ki/positionsermittlung` | businessKey, handwerkerId, sprachschnipsel, vorlage | ai `POST /ai/analysen` | **202**; 4xx → **422** `POSITIONSERMITTLUNG_ABGELEHNT` |
| 04 Dokument an Kunden senden | `/process-api/dokumente/versand` | businessKey, handwerkerId, documentType | invoice `GET …/send-attempts`; nur wenn noch nicht `SENT`: `POST /documents/{offers\|invoices}/{bk}/share` (Angebot mit Annahme-Link aus `GET /offers/{bk}`) | 204 |
| 05 Angebotserinnerung an Kunden senden | `/process-api/dokumente/erinnerung` | businessKey, customerId | – (fehlt im invoice-service) | 204 |
| 05 Angebot als abgelaufen kennzeichnen | `/process-api/angebote/abgelaufen` | businessKey, handwerkerId | – (Status fehlt im offer-service) | 204 |
| 06 Rechnungsentwurf aus Angebot erstellen | `/process-api/rechnungen/rechnungsentwurf` | businessKey, handwerkerId | offer `POST /rechnungen/{bk}/erstellen` (gibt den vorhandenen Entwurf zurück) | 204 |

### 4.1 Muster eines Service-Tasks

```xml
<bpmn:serviceTask id="…" camunda:asyncBefore="true">
  <bpmn:extensionElements>
    <camunda:connector>
      <camunda:inputOutput>
        <camunda:inputParameter name="url">http://process-api:8080/process-api/…</camunda:inputParameter>
        <camunda:inputParameter name="method">POST</camunda:inputParameter>
        <camunda:inputParameter name="headers">…Content-Type/Accept: application/json…</camunda:inputParameter>
        <camunda:inputParameter name="payload">
          <camunda:script scriptFormat="JavaScript">var angebotRequest = {
  businessKey: execution.getProcessBusinessKey(),
  handwerkerId: execution.getVariable("handwerkerId")
};
JSON.stringify(angebotRequest);</camunda:script>
        </camunda:inputParameter>
        <camunda:outputParameter name="httpStatus">
          <camunda:script scriptFormat="JavaScript">if (statusCode &lt; 200 || statusCode &gt; 299) {
  throw new Error("process-api HTTP " + statusCode + ": " + response);
}
statusCode;</camunda:script>
        </camunda:outputParameter>
      </camunda:inputOutput>
      <camunda:connectorId>http-connector</camunda:connectorId>
    </camunda:connector>
    <camunda:inputOutput>
      <camunda:inputParameter name="httpStatus">${null}</camunda:inputParameter>  <!-- bleibt lokal am Task -->
    </camunda:inputOutput>
    <camunda:failedJobRetryTimeCycle>R3/PT1M</camunda:failedJobRetryTimeCycle>
  </bpmn:extensionElements>
</bpmn:serviceTask>
```

### 4.2 Fehler

| process-api antwortet | Bedeutung | BPMN |
|---|---|---|
| 2xx | ok | Token läuft weiter |
| 400 `PFLICHTFELD_FEHLT` / `UNGUELTIGER_WERT` | Variable fehlt oder ist falsch benannt | 3 Retries → Incident |
| 422 + `fehlercode` | Backend lehnt ab (4xx) | 03: BPMN-Error `POSITIONSERMITTLUNG_ABGELEHNT`; sonst Incident |
| 502 `BACKEND_FEHLER` / `BACKEND_NICHT_ERREICHBAR` / `TECHNISCHES_TOKEN_FEHLT` | Backend 5xx, nicht erreichbar, kein Token | 3 Retries im Minutenabstand → Incident |

Fehler-Body: `{ "fehlercode": "…", "meldung": "…", "backend": "offer-service", "backendStatus": 409 }`.

### 4.3 Konfiguration der process-api

| Variable | lokal | live |
|---|---|---|
| `AI_SERVICE_STUB` / `OFFER_SERVICE_STUB` / `INVOICE_SERVICE_STUB` | `false` / `true` / `true` | `false` |
| `PROCESS_API_TECHNICAL_TOKEN_ENABLED` | `false` | `true` |
| `PROCESS_API_TOKEN_URL` | – | `http://werkmundo-keycloak:8080/realms/werkmundo/protocol/openid-connect/token` |
| `PROCESS_API_OIDC_CLIENT_ID` / `_SECRET` | – | `process-api` / Portainer-Variable |
| `FRONTEND_URL` | `http://localhost:5173` | `https://werkmundo.winfprojekt.de` |

Technischer Aufrufer im Backend: offer-service (`/angebote/{bk}/entwurf`, `GET /offers/{bk}`,
`DELETE /api/offers/{bk}`, `/rechnungen/{bk}/erstellen`) und invoice-service (`DocumentResource`) akzeptieren
die Realm-Rolle `process-engine` und nehmen den Handwerker aus `X-Handwerker-Id`.

## 5. Variablen je Prozess

| Prozess | `camunda:in` | im Prozess gesetzt | lokal | `camunda:out` |
|---|---|---|---|---|
| 01 angebotsabwicklung | Start: customerId, handwerkerId, sprachschnipsel, vorlage | ergebnisAngebotsentwurfserstellung, ergebnisKundenentscheidungseinholung, rechnungsnummer | httpStatus | – |
| 02 angebotsentwurfserstellung | handwerkerId, sprachschnipsel, vorlage | angebotspositionen, ergebnisPositionsermittlung, angebotspruefergebnis, ergebnisAngebotsentwurfserstellung | httpStatus | ergebnisAngebotsentwurfserstellung |
| 03 positionsermittlung | handwerkerId, sprachschnipsel, vorlage | positionsermittlungErfolgreich, angebotspositionen, ergebnisKI, ergebnisPositionsermittlung | httpStatus | angebotspositionen, ergebnisPositionsermittlung |
| 04 dokumentenversand | documentType, handwerkerId | – | httpStatus | – |
| 05 kundenentscheidungseinholung | customerId, handwerkerId | kundenentscheidung, ergebnisKundenentscheidungseinholung | httpStatus | ergebnisKundenentscheidungseinholung |
| 06 rechnungsstellung | handwerkerId | rechnungspruefergebnis, rechnungsnummer | httpStatus | rechnungsnummer |

Ergebniswerte: `ANGEBOTSENTWURF_BESTAETIGT | _DIREKT_ANGENOMMEN | _DIREKT_ABGELEHNT | _NICHT_VERSENDET`,
`POSITIONEN_ERMITTELT | POSITIONSERMITTLUNG_FEHLGESCHLAGEN`, `ANGEBOT_ANGENOMMEN | _ABGELEHNT | _ABGELAUFEN`.

## 6. Änderungen an den Modellen gegenüber BPMN Final (archiv5)

Technisch nötig:
- **01:** Timer „3 Monate“ hatte keine Dauer, der Ausgang „gespeichert“ keine Bedingung.
- **02:** leeres Skript (Deployment-Fehler), Service-Task ohne Implementierung (Deployment-Fehler), Empfangsaufgabe ohne Nachricht, Ausgang ohne Bedingung.
- **03:** Ausgang „nein“ ohne Bedingung, jetzt Default-Fluss.
- **05:** Der Code sendet zwei Nachrichten → eingeklappter Subprozess mit Event-Based Gateway; Erinnerung und Frist hängen daran.
- **Alle:** `delegateExpression` → `http-connector`; Namen nach Abschnitt 2.

Angepasst an das Frontend (bestätigt):
- **02 „Angebotsentwurf prüfen“** hat vier Ausgänge: versendet · ✓ am Entwurf · ✗ am Entwurf · Timer 3 Monate.
  „Verwerfen“ und „Speichern“ entfallen (kein Auslöser in der App).
- **01:** Routing der vier Ergebnisse; „direkt angenommen“ läuft über ein Gateway in die Rechnungsstellung.
  Neuer Task „Angebotsentwurf löschen“; der Timer sitzt jetzt in 02.
- **06:** „Auftragsabschluss“ = Rechnung angelegt; `rechnungsnummer` kommt per Nachricht beim Versand.

## 7. Betrieb und Test

- Live (Portainer-Stack `deploy/docker-compose.yml`): `werkmundo-process-engine` (BPMN 01–06 im Image,
  H2 im Volume `werkmundo-process-engine-data`) und `werkmundo-process-api`. Einrichtung und Testdurchlauf:
  [processengine/TESTANLEITUNG.md](../../processengine/TESTANLEITUNG.md).
- Status eines Angebots: `python3 processengine/prozess-status.py <businessKey>`.
- Lokal (Stub-Modus): `./processengine/test-durchlauf.sh` spielt alle Nachrichten selbst.
- Rückfall ohne Engine: `AI_DIRECT_ENABLED=true` (offer-service sendet dann keine Nachrichten).

## 8. Offene Punkte

1. **Fehlende Backend-Funktionen:** Status ABGELAUFEN (offer-service) und Erinnerungs-Mail (invoice-service) – die process-api antwortet bis dahin ohne Aufruf mit 204.
2. **Angebot ohne Positionen:** Das Frontend lässt den Versand ohne Positionen nicht zu. Ein leerer Entwurf muss erst bearbeitet werden.
3. **Kopien und Entwürfe ohne Kunde** laufen ohne Prozess (bewusst).
4. **Windows-Start:** `scripts/Start-Local.ps1` kennt `-WithPe` nicht.
