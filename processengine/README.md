# Process Engine (CIB seven)

BPMN-Modelle der Angebotsabwicklung. Datenvertrag, Endpunkte und Nachrichten:
[contracts/service-contract/SERVICE-CONTRACT.md](../contracts/service-contract/SERVICE-CONTRACT.md).

| Datei | Prozess-Key | Aufgabe |
|---|---|---|
| `bpmn/01_AngebotsabwicklungFINAL.bpmn` | `angebotsabwicklung` | Top-Level, Start per Nachricht `angebotPayload` |
| `bpmn/02_AngebotsentwurfserstellungFINAL.bpmn` | `angebotsentwurfserstellung` | KI-Positionen → Entwurf → versendet / ✓ / ✗ / 3 Monate nichts |
| `bpmn/03_PositionsermittlungFINAL.bpmn` | `positionsermittlung` | Auftrag an den ai-service, warten auf `angebotspositionenEingegangen` |
| `bpmn/04_DokumentenversandFINAL.bpmn` | `dokumentenversand` | Angebot (`OFFER`) oder Rechnung (`INVOICE`) an den Kunden senden (nichts doppelt) |
| `bpmn/05_KundenentscheidungseinholungFINAL.bpmn` | `kundenentscheidungseinholung` | `angebotAngenommen` / `angebotAbgelehnt`, Erinnerung, Frist |
| `bpmn/06_RechnungsstellungFINAL.bpmn` | `rechnungsstellung` | Rechnung angelegt → Entwurf → Rechnung versendet → Versand |

Jeder Service-Task ruft per `http-connector` die `contracts/process-api` auf. Die antwortet nur mit dem
HTTP-Status (2xx = weiter). Aktionen in der App meldet der offer-service per Nachricht
(`POST /engine-rest/message`), aber nur, wenn eine Instanz darauf wartet.

## Live-Server

Einrichtung (Keycloak-Client, Portainer, Proxy Host) und Testdurchlauf in der App:
[TESTANLEITUNG.md](TESTANLEITUNG.md). Status eines Angebots:

```sh
ENGINE_URL=https://werkmundo-engine.winfprojekt.de/engine-rest ENGINE_USER=… ENGINE_PASSWORD=… \
  python3 processengine/prozess-status.py <businessKey>
```

## Lokal starten und testen

```sh
./scripts/start-local.sh --with-pe       # Engine + process-api, offer-service ohne KI-Direktmodus
./processengine/test-durchlauf.sh        # Durchlauf 01 → 06
```

| Was | URL | Login |
|---|---|---|
| Cockpit | <http://localhost:8085/camunda/app/cockpit/> | demo / demo |
| Engine-REST | <http://localhost:8085/engine-rest> | – |
| process-api (Swagger) | <http://localhost:8088/q/swagger-ui> | – |

Die Modelle 01–06 sind ins Engine-Image eingebaut (lokal zusätzlich als Volume eingebunden) und werden
beim Start deployt. Nach einer Änderung am Modell lokal: `docker restart wm-local-process-engine`,
live: Image neu bauen (Workflow *Deploy-Images*) und in Portainer *Pull and redeploy*.

Das Engine-Image (`docker/Dockerfile`) ist CIB seven Run 2.1.0 plus `cibseven-connect-connectors-all`.
Ohne das fehlt der `http-connector`.

## Fehlersuche

- `docker logs -f wm-local-process-api`: jeder Aufruf aus BPMN (`BPMN -> process-api …`) und die Weiterleitung.
- `docker logs -f wm-local-process-engine`: Request und Response des http-connectors (Log-Level DEBUG).
- Antwortet die process-api nicht mit 2xx, wiederholt die Engine den Schritt 3× im Minutenabstand.
  Danach erscheint ein Incident mit der Fehlermeldung der process-api im Cockpit.
