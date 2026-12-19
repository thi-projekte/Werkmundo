# Testanleitung: Process Engine auf dem Live-Stack (winfprojekt.de)

Die Engine orchestriert den Ablauf aus den Modellen 01–06. Das Frontend bleibt unverändert: Jede
Aktion in der App landet wie bisher beim offer-service, und der meldet sie per Nachricht an die Engine.
Die Engine ruft über die process-api die Services auf. Details: `contracts/service-contract/SERVICE-CONTRACT.md`.

## A. Einmalige Einrichtung

### 1. Keycloak (Admin-Konsole, Realm `werkmundo`)

Der Realm-Import in `deploy/keycloak/werkmundo-realm.json` enthält die Einträge schon, greift aber nur
bei einem neuen Realm. Im laufenden Keycloak einmal von Hand anlegen:

1. *Realm roles* → *Create role* → Name `process-engine`.
2. *Clients* → *Create client* → Client ID `process-api` → *Next*:
   *Client authentication* **an**, *Service accounts roles* **an**, *Standard flow* und
   *Direct access grants* **aus** → *Save*.
3. Im Client `process-api` → *Service accounts roles* → *Assign role* → Filter *Realm roles* →
   `process-engine` zuweisen.
4. *Credentials* → *Client secret* kopieren (für `PROCESS_API_OIDC_CLIENT_SECRET`).

### 2. Images bauen

Branch pushen, dann in GitHub *Actions* → *Deploy-Images* → *Run workflow* → Branch
`feature/bpmn-to-backend-integration`. Die Images bekommen den Tag
`feature-bpmn-to-backend-integration` (alle Services, auch `werkmundo-process-engine` und
`werkmundo-process-api`). Neue Pakete in GitHub unter *Packages* auf **Public** stellen, falls
Portainer ohne Registry-Token zieht.

### 3. Portainer (Stack `werkmundo`)

1. *Stacks* → `werkmundo` → *Editor* bzw. *Git settings*: Reference
   `refs/heads/feature/bpmn-to-backend-integration` (die neue Compose-Datei mit Engine und process-api).
2. Umgebungsvariablen ergänzen:

   | Variable | Wert |
   |---|---|
   | `IMAGE_TAG` | `feature-bpmn-to-backend-integration` |
   | `PE_ADMIN_PASSWORD` | Passwort für Cockpit (Benutzer `admin`, gilt ab dem ersten Start) |
   | `PROCESS_API_OIDC_CLIENT_SECRET` | Secret aus Schritt 1.4 |

3. *Pull and redeploy*.

Achtung: Der Live-Stack läuft dann komplett mit den Images aus dem Branch. **Zurück auf den alten Stand:**
Reference wieder `refs/heads/main`, `IMAGE_TAG` leeren, *Pull and redeploy*. Nur die Engine abschalten,
ohne den Branch zurückzunehmen: `AI_DIRECT_ENABLED=true` setzen.

### 4. Nginx Proxy Manager

1. *Access Lists* → *Add Access List* → Name `werkmundo-engine`, unter *Authorization* Benutzer und
   Passwort anlegen.
2. *Proxy Hosts* → *Add Proxy Host*: Domain `werkmundo-engine.winfprojekt.de`, Scheme `http`,
   Forward Hostname `werkmundo-process-engine`, Port `8080`, *Access List* `werkmundo-engine`,
   SSL: *Request a new certificate*, *Force SSL*.

### 5. Prüfen

<https://werkmundo-engine.winfprojekt.de/camunda/app/cockpit/> öffnen (erst Access List, dann
`admin` / `PE_ADMIN_PASSWORD`). Unter *Processes* müssen sechs Definitionen stehen:
`angebotsabwicklung`, `angebotsentwurfserstellung`, `positionsermittlung`, `dokumentenversand`,
`kundenentscheidungseinholung`, `rechnungsstellung`.

Status-Skript auf deinem Mac einrichten:

```sh
export ENGINE_URL=https://werkmundo-engine.winfprojekt.de/engine-rest
export ENGINE_USER=<Access-List-Benutzer> ENGINE_PASSWORD=<Access-List-Passwort>
python3 processengine/prozess-status.py            # letzte 10 Angebote
python3 processengine/prozess-status.py <businessKey>
```

Den `businessKey` zeigt die App in der Adresszeile (`/angebote/<businessKey>/bearbeiten`).

## B. Testdurchlauf in der App

Nach jedem Schritt `python3 processengine/prozess-status.py <businessKey>` ausführen oder die Instanz im
Cockpit öffnen.

| # | In der App | Erwartung in der Engine |
|---|---|---|
| 1 | **Angebot per Sprache erstellen** (mit Kunde) | Die App zeigt wie bisher den Entwurf mit Positionen (dauert so lange wie die KI). 03 *positionsermittlung* COMPLETED; 02 wartet bei „Angebotsentwurf prüfen“ auf `angebotspruefergebnisEingegangen`, `angebotAngenommen`, `angebotAbgelehnt` (+ Timer 3 Monate) |
| 2 | Positionen ändern, **Entwurf speichern** | keine Änderung im Prozess |
| 3 | **Angebot versenden** | 02 COMPLETED (`ANGEBOTSENTWURF_BESTAETIGT`), 04 COMPLETED („schon versendet“ im Log der process-api), 05 wartet auf `angebotAngenommen` / `angebotAbgelehnt` |
| 4 | Kunde **nimmt über den Link an** (oder ✓ in der Liste) | 05 COMPLETED (`ANGEBOT_ANGENOMMEN`), 06 wartet auf `auftragsabschlussEingegangen` |
| 5 | **Rechnung erstellen** | 06 „Rechnungsentwurf aus Angebot erstellen“ fertig, wartet auf `rechnungspruefergebnisEingegangen` |
| 6 | Rechnung prüfen und **versenden** | 06 → 04 COMPLETED, 01 COMPLETED mit `rechnungsnummer` |

Weitere Pfade:

| In der App | Erwartung |
|---|---|
| ✓ an einem **Entwurf** | 02 endet mit `ANGEBOTSENTWURF_DIREKT_ANGENOMMEN`, 01 geht direkt zu 06 |
| ✗ an einem **Entwurf** | 02 endet mit `ANGEBOTSENTWURF_DIREKT_ABGELEHNT`, 01 endet mit „Angebot abgelehnt“ |
| Kunde lehnt ab | 05 → 01 endet mit „Angebot abgelehnt“ |
| **Kopie** / „Ohne Kunde als Entwurf speichern“ | keine Prozessinstanz; im Log des offer-service steht „Keine Prozessinstanz wartet auf …“ |
| Entwurf 3 Monate nicht versendet | 02 → 01 „Angebotsentwurf löschen“ (zum Testen im Cockpit den Timer-Job ausführen: *Jobs* → *Execute*) |

## C. Wenn etwas hängt

- **Incident im Cockpit** (oder `✖ INCIDENT` im Status-Skript): Die Meldung enthält Status und Fehler der
  process-api, z. B. `process-api HTTP 422: … offer-service hat den Aufruf abgelehnt (HTTP 403)`.
  Nach der Korrektur im Cockpit *Retry*.
- **Logs** in Portainer: `werkmundo-process-api` (jeder Aufruf aus BPMN und die Weiterleitung),
  `werkmundo-offer` (gesendete und übersprungene Nachrichten), `werkmundo-process-engine`
  (`PE_CONNECTOR_LOG_LEVEL=DEBUG` zeigt Request und Response jedes http-connectors).
- **403 vom offer- oder invoice-service:** Der Service-Account hat die Realm-Rolle `process-engine` nicht
  (Schritt A.1.3), oder das Secret stimmt nicht.
- **Angebot bleibt nach dem Erstellen leer (Status IN_BEARBEITUNG):** Die Engine hat den Entwurf nicht
  innerhalb von 50 s angelegt (`PE_ENTWURF_WARTEZEIT_SEKUNDEN`). Sobald die Engine den Schritt nachholt,
  ist der Entwurf da; Ursache im Status-Skript bzw. Incident ansehen.
