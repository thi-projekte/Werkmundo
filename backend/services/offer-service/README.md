# Offer-Service

Java 25 / Quarkus 3.40.1.1. Ein Maven-Modul enthält die bisherigen
Dashboard-, Rechnungs-, Sprach- und Prozessfunktionen sowie die strukturierte
Auftraggeber-API. Im PostgreSQL-Betrieb verwenden beide Angebots-APIs dasselbe
Repository-Datenmodell und denselben Angebotsbestand.

## Schnittstellen

Die bisherigen Verträge unter `/offers`, `/angebote`, `/dashboard`,
`/rechnungen` und `/speech-capture` bleiben als Kompatibilitätsschnittstellen
erhalten. Ihre Datenformate und Prozessstatus werden nicht pauschal umbenannt.

### Aufrufer der Angebotsrouten

| Route | Aufrufer und Zweck |
|---|---|
| `/offers` | Das Frontend legt Angebote an, lädt sie und bearbeitet Entwürfe. Der Invoice-Service lädt über `GET /offers/{businessKey}` die Angebotsdaten. Die Process API liest diese Route für den Dokumentversand. |
| `/angebote` | Die Process API legt hier Entwürfe an. Der bestehende öffentliche Kundenlink nutzt `/angebote/annahme/{token}`. |
| `DELETE /api/offers/{businessKey}` | Das Frontend löscht Angebotsentwürfe; die Process API nutzt dieselbe Route für die BPMN-gesteuerte Löschung. |
| `/api/offers/{businessKey}/customer` | Strukturierte Kunden-API mit eigenen Gateway-Regeln für Abruf und Entscheidungen. |

### Strukturierte Auftraggeber-API

Die strukturierte Auftraggeber-API liegt unter `/api/offers`:

| Methode | Pfad relativ zu `/api/offers` | Zweck |
|---|---|---|
| POST / GET | leer | Angebot mit Business-Key anlegen / eigene Angebote auflisten |
| GET / PUT / DELETE | `/{businessKey}` | Eigenes Angebot lesen, ändern oder löschen |
| POST | `/{businessKey}/approve` | Freigeben und Kundenzugriffstoken ausstellen |
| POST | `/{businessKey}/sent` | Versandstatus setzen |
| POST | `/{businessKey}/cancel` | Stornieren |
| GET | `/{businessKey}/customer` | Kundenzugriff mit Token |
| POST | `/{businessKey}/customer/accept` | Annehmen |
| POST | `/{businessKey}/customer/reject` | Ablehnen |
| POST | `/{businessKey}/customer/changes` | Änderungswunsch übermitteln |

Handwerkeraktionen prüfen die authentifizierte Identität und den Besitzer.
Die strukturierte Kunden-API erwartet `X-Offer-Access-Token`; sie speichert
Hash und Ablaufzeit. Der bestehende Annahmelink verwendet weiterhin den
bisherigen separaten Annahmetoken. Eine Vereinheitlichung ist noch offen.

`OfferStatusMapper` übersetzt die Prozesszustände. Bei unverändertem
fachlichem Status bleibt der genauere Prozessstatus erhalten. Laufende
KI-Verarbeitung wird als `PROCESSING` abgebildet und ist kein editierbarer
Entwurf. Anfahrtspositionen werden als `TRAVEL` abgebildet.

## Persistenz und Migration

`OfferJpaRepository` verwendet die bestehenden Entity-Klassen unter
`de.werkmundo.offer`. Die vorherigen separaten
Squad-Entity-Klassen sind entfernt. Maßgebliche Tabellen sind `offer`,
`offer_position`, `offer_status_history` und ihre ergänzenden Tabellen.
Rechnungen liegen weiterhin in derselben fachlichen Offer-Datenbank.
Dokumente besitzen eine eigene Datenbank im Invoice-Service.

V1 bleibt unverändert. V2 ersetzt ausschließlich leere Squad-Ausgangstabellen
durch das gemeinsame Schema. Enthält eine dieser Tabellen Datensätze, bricht
V2 ab. V2 ist keine Datenmigration für gefüllte Squad-Datenbanken und keine
Übernahmeanleitung für eine bestehende Serverdatenbank aus `main`.
Vor einer solchen Übernahme ist eine gesonderte Datenmigration erforderlich.

Hibernate validiert das Flyway-Schema. Die explizite Snake-Case-Namensstrategie
muss mit den in der Migration definierten Spaltennamen übereinstimmen.
Angewendete Migrationen dürfen nicht nachträglich geändert werden.

## Prüfung

Im Repository-Hauptordner mit Java 25 und laufendem Docker Desktop:

```powershell
.\scripts\Test-Auftraggeber.ps1
```

Das Skript startet die getrennten PostgreSQL-Testdatenbanken. Erforderliche
Passwörter werden aus der Umgebung übernommen oder abgefragt. HTTP-Regressionen
verwenden ein isoliertes H2-Profil; die Persistenztests verwenden ausdrücklich
`OfferPostgresTestProfile` und PostgreSQL. Fehlende oder übersprungene
Datenbanktests führen im Gesamtskript zu einem Fehler.

Die Tests prüfen unter anderem den gemeinsamen Angebotsbestand und den Erhalt von Prozessstatus und Historiennotizen. Browser, Keycloak und Process Engine werden zusätzlich im integrierten Ablauf geprüft.

## Zuständigkeiten und Ablage

- `api`, `application` und `domain` enthalten die strukturierte Angebots-API, Anwendungsfälle und das Fachmodell.
- `offer` und `invoice` enthalten weiterhin bestehende Schnittstellen und Abläufe. Änderungen an diesen Paketen müssen ihre Aufrufer im Frontend und in der Process API berücksichtigen.
- Technische Adapter liegen in `infrastructure` oder im Paket der jeweiligen Integration. Tests liegen unter `src/test/java`, versionierte Flyway-Migrationen unter `src/main/resources/db/migration`.
- PDF-Erzeugung und SMTP-Versand liegen im [Invoice-Service](../invoice-service/README.md). Die Verlagerung der Rechnungsnummernvergabe wird in #206 behandelt.

## Angenommener Angebotsstand (#202)

`V8__add_offer_snapshot.sql` ergänzt eine nullable TEXT-Spalte. Der vorhandene
POST `/offers/{businessKey}/mail-dispatch-number` liefert weiterhin `offerNumber`
und zusätzlich `snapshot` mit `reference`, `customerId`, `kundendaten` und `positions`.
Er hält damit den Stand vor der PDF-Erzeugung in der eigenen Datenbank fest.
Das Frontend verwendet diese Werte für das PDF und übergibt bei der anschließenden
Versandbestätigung `snapshotReference`. Eine andere oder inzwischen ungültige
Referenz wird mit HTTP 409 abgewiesen. Neue Kundenlinks tragen dieselbe Referenz
im Tokenpfad (`annahmeToken~reference`); Anzeige und Entscheidung über einen
überholten Stand oder ohne die zugehörige Referenz werden abgewiesen. Die
Datenbank-Tokens werden nicht geändert; alte Links zu Bestandsangeboten ohne
Snapshot bleiben im bisherigen Format nutzbar.
Speichern von Entwurfspositionen oder einer
Kundenzuordnung macht eine vorherige Vorbereitung ungültig. Vor Versand darf neu
vorbereitet werden; nach Versand wird der Datenstand nicht ersetzt.

`GET /offers/{businessKey}` liefert für versendete/angenommene Angebote
`kundendaten` und `positions` aus der gespeicherten Kopie. Der `businessKey`
identifiziert diesen Angebotsstand. Beide bestehenden Rechnungserstellungswege
übernehmen diese Daten unabhängig; eine direkte manuelle Annahme eines Entwurfs
hält dessen Daten ebenfalls fest. Die bereits bestehenden sonstigen
Status-/Prozesswege bleiben erhalten.

Die Datenbanken bleiben getrennt. Bestehende angenommene Angebote ohne gespeicherten
Stand werden nicht aus aktuellen Stammdaten rekonstruiert (HTTP 422 bei neuer
Rechnungserstellung). Vorhandene Rechnungen bleiben wiederverwendbar. Neue
Duplizier-/Ersetzungsfunktionen oder BPMN-Steuerung sind nicht Teil von #202.
