# Invoice-Service

Java 25 / Quarkus 3.40.1.1. Der aktuelle Stand enthält REST-Endpunkte,
Besitzerprüfungen, ein PostgreSQL-Repository und eine Flyway-Migration für
Dokumentmetadaten, PDF-Inhalte und protokollierte Versandversuche.
Rechnungs-PDFs werden mit PDFBox erzeugt; E-Mails werden über Mailpit
(lokal) oder den konfigurierten SMTP-Server versendet.

## Zuständigkeiten und Ablage

Rechnungsentwürfe liegen in den Paketen `api`, `application` und `domain`. Das Paket `document` bündelt die gemeinsame Dokumentlogik für Angebote und Rechnungen. Technische Adapter übernehmen PDF-Erzeugung, Speicherung und Versand. Tests liegen unter `src/test/java`, Migrationen unter `src/main/resources/db/migration`.

## Datenbank

Die Migration `V1__create_documents.sql` legt `documents` mit Besitzer,
Dokumenttyp, Referenz, Empfänger, Dateiname, PDF-Bytes (`bytea`) und
Erstellungszeitpunkt an. `V8__add_document_send_attempts.sql` ergänzt
`document_send_attempts` mit Dokumentreferenz, Empfänger, Zeitstempeln,
Ergebnis und Fehlertext. SQL-Parameter werden gebunden.

Pro Besitzer, Typ und Referenz wird ein finales Dokument verwendet. Vor dem
ersten Versand kann es aktualisiert werden; sobald ein Versandversuch begonnen
hat, bleiben PDF und Dokumentnummer für weitere Versuche unverändert.

`docker-compose.db.yml` stellt eine eigene PostgreSQL-17-Datenbank auf
`127.0.0.1:55433` bereit: Datenbank `document_db`, Benutzer `document_user`.
Vor dem Start `DOCUMENT_DB_PASSWORD` als Umgebungsvariable setzen, dann
`docker compose -f docker-compose.db.yml up -d --wait` ausführen.
Die Datenbank des Offer-Service wird nicht mitverwendet. Das benannte Volume
bleibt bei `docker compose -f docker-compose.db.yml down` erhalten.

Für eine separat bereitgestellte PostgreSQL-Datenbank konfigurieren:

| Umgebungsvariable | Zweck |
|---|---|
| `DOCUMENT_STORAGE_POSTGRES_ENABLED=true` | Repository, Datenquelle und Migration aktivieren |
| `QUARKUS_DATASOURCE_JDBC_URL` | JDBC-URL der eigenen Dokumentdatenbank |
| `QUARKUS_DATASOURCE_USERNAME` | Datenbankbenutzer |
| `QUARKUS_DATASOURCE_PASSWORD` | Kennwort zur Laufzeit |

Ohne aktivierte PostgreSQL-Speicherung gibt es außerhalb der Tests keine
alternative Speicherimplementierung. Speicherendpunkte antworten dann mit
`503 Service Unavailable`.

## Schnittstellen

`POST /invoices/drafts` erstellt für ein eigenes, angenommenes Angebot einen
unabhängig gespeicherten Rechnungsentwurf mit Status `ENTWURF` und Referenz
`offerBusinessKey`. Die Anfrage enthält `businessKey` und einen UUID-Header
`Idempotency-Key`. Nummernvergabe und PDF-Erstellung erfolgen dabei nicht.
Für #202 erwartet der Invoice-Service von `GET /offers/{businessKey}` genau den
angenommenen, unveränderlichen Angebotsdatensatz (`status: ANGENOMMEN`) mit
`positions` und `kundendaten`. Letzteres enthält `vorname`, `nachname`, `email`,
`strasse`, `hausnummer`, `plz` und `ort` aus diesem Angebotsstand. Der übergebene
`businessKey` identifiziert diesen Stand und wird als `offerBusinessKey` gespeichert;
es erfolgt keine Auswahl eines neueren Angebots. Die Kundendaten werden nicht
mehr aus den aktuellen User-Service-Stammdaten nachgeladen. Fehlt `kundendaten`,
antwortet die Erstellung mit HTTP 422 und speichert keinen neuen Entwurf.

Der Offer-Service stellt diesen Vertrag bereit: Vor dem manuellen Versand hält er Kundendaten und Positionen in seiner eigenen
Datenbank fest. Die vorhandene Versandvorbereitung liefert diesen Stand samt
Referenz; daraus entsteht das PDF. Die Versandbestätigung prüft dieselbe Referenz.
Zwischenzeitliche Entwurfsänderungen machen die Vorbereitung ungültig. Auch eine
unmittelbare manuelle Annahme eines Entwurfs hält dessen Daten fest. Der bestehende Abruf liefert diesen Stand;
spätere Stammdatenänderungen verändern ihn nicht. Beide bestehenden
Rechnungserstellungswege verwenden diese Datenkopie. Jedes überarbeitete Angebot
hat entsprechend #124 einen eigenen `businessKey`; #202 ergänzt keine eigene
Duplizierfunktion oder BPMN-Steuerung.

Für bereits angenommene Altangebote ohne festgehaltenen Datenstand wird keine
historische Kopie aus heutigen Stammdaten erfunden: Neue Rechnungsentwürfe werden
mit HTTP 422 abgewiesen. Bereits gespeicherte Rechnungen bleiben abrufbar und
werden bei Wiederholung weiterverwendet. Die Angebotsansicht verwendet weiterhin
den vorhandenen Rechnungsweg im Offer-Service.

Die Rechnungs- und Dokumentendpunkte erfordern eine Anmeldung. Für die
Kundenansicht gibt es einen öffentlichen PDF-Abruf. Der vollständige
Kundenlink enthält dafür den Freigabeschlüssel im Parameter `pdf`.

| Methode | Pfad | Zweck |
|---|---|---|
| GET | `/documents` | Metadaten eigener Dokumente |
| GET | `/documents/{documentId}` | Metadaten eines eigenen Dokuments |
| GET | `/documents/offers/{businessKey}` | Metadaten des neuesten eigenen Angebotsdokuments |
| GET | `/documents/offers/{businessKey}/send-attempts` | Versandhistorie des Angebots |
| GET | `/documents/invoices/{businessKey}/send-attempts` | Versandhistorie der Rechnung |
| GET | `/documents/{documentId}/pdf` | PDF als Download |
| GET | `/documents/{documentId}/pdf?inline=true` | PDF für die Browser-Vorschau |
| GET | `/documents/offer-pdfs/{accessKey}` | Freigegebenes Angebots-PDF ohne Anmeldung abrufen |
| POST | `/documents/offers/{documentId}/pdf-access` | Freigabeschlüssel für ein eigenes Angebots-PDF abrufen |
| POST | `/documents/invoices/{businessKey}/generate` | Rechnungsdokument aus `rechnungsentwurf` erzeugen |
| POST | `/documents/offers/{businessKey}/generate` | Angebotsdokument aus `snapshot` erzeugen |
| POST | `/documents/offers/{businessKey}/preview` | Nicht gespeicherte Angebots-PDF-Vorschau erzeugen |
| POST | `/documents/offers/{businessKey}/share` | Angebotsdokument versenden oder ausdrücklich erneut versenden |
| POST | `/documents/invoices/{businessKey}/share` | Rechnungsdokument versenden oder ausdrücklich erneut versenden |

Die Versandendpunkte nehmen eine `attemptId` (UUID) und ein `resend`-Flag
entgegen und liefern den Versuch mit `IN_PROGRESS`, `SENT` oder `FAILED`
zurück. Wiederholte Anfragen mit derselben ID lösen keinen weiteren Versand
aus. Ein erneuter Versuch verwendet eine neue ID sowie `resend: true` und
greift auf dasselbe gespeicherte PDF zurück. Bei Angeboten werden nur noch
gültige, nicht stornierte Angebote erneut versendet.

Der Rechnungsentwurf enthält unter `rechnungsentwurf` die Felder
`rechnungsnummer`, `createdAt`, `gesamtPreis`, `kundendaten` und `positions`.
`issuer` kann optionale
Absenderdaten enthalten. Für den ersten Entwurf wird `gesamtPreis` als Netto-
und Gesamtbetrag verwendet; die Währung ist EUR.

Angebots- und Rechnungs-PDFs verwenden dasselbe Layout mit Werkmundo-Logo und
Markenfarben. Das Rechnungs-PDF zeigt entweder `ENTWURF` oder die vergebene
Rechnungsnummer.
Angezeigt werden die Absenderfelder, die im Profil vorhanden sind.

Die Angebotsvorschau speichert das PDF nicht. Sie kann auch ohne Positionen
erstellt werden; ein leeres PDF wird nicht als versendbares Dokument gespeichert.

## Betrieb

Der Invoice-Service ist in `local-setup/docker-compose.integrated.yml`
und `deploy/docker-compose.yml` eingebunden. Für authentifizierte Aufrufe
prüft der Service die Identität über Keycloak und ermittelt den Besitzer
aus dem JWT-Claim `sub`.

Lokal fängt Mailpit die Testmails ab. Im Deployment verwendet der Service
den SMTP-Server aus der Stack-Konfiguration. Eine SMTP-Sandbox erlaubt
Online-Tests von Nachrichten, PDF-Anhängen und Kundenlinks. Für die
Zustellung an Kunden ist ein Live-SMTP-Dienst erforderlich.

Zur Online-Abnahme je ein Testangebot und eine Testrechnung versenden.
Die PDF-Anhänge im Testpostfach prüfen und den vollständigen Angebotslink
in einem Inkognito-Fenster öffnen. Die Angebotsvorschau soll ohne
Anmeldung angezeigt werden.

## Tests

Mit Java 25 im Serviceverzeichnis:

```powershell
.\mvnw.cmd -B '-Dquarkus.http.test-port=18082' test
```

Die API-Tests verwenden Testidentitäten, ein In-Memory-Repository, drei feste
Bytes als PDF und einen simulierten Sender. Sie prüfen unter anderem
idempotenten Versand, protokollierte Fehler und den Schutz stornierter Angebote.
Sie prüfen API-Verhalten und Besitzertrennung. Sie bestätigen weder echte
PDF-Erzeugung oder E-Mail-Zustellung noch das PostgreSQL-Repository.

Zusätzliche PostgreSQL-Tests prüfen binäre Inhalte, Besitzertrennung,
Dokumentversionen, unveränderte PDFs nach Versandbeginn und die Flyway-Migration.
Ohne `DOCUMENT_DB_TESTS=true` werden diese Tests übersprungen. Für den vollständigen
Lauf mit laufender Dokumentdatenbank:

```powershell
$env:DOCUMENT_DB_TESTS = 'true'
$env:QUARKUS_DATASOURCE_JDBC_URL = 'jdbc:postgresql://127.0.0.1:55433/document_db'
$env:QUARKUS_DATASOURCE_USERNAME = 'document_user'
$env:QUARKUS_DATASOURCE_PASSWORD = $env:DOCUMENT_DB_PASSWORD
.\mvnw.cmd -B '-Dquarkus.http.test-port=18082' clean verify
```

Die Tests verwenden eindeutig erzeugte Testbesitzer und entfernen nur ihre
eigenen Testdokumente. Ein automatischer Gesamtlauf beider Services steht im
Repository-Root unter `scripts/Test-Auftraggeber.ps1`. Die GitHub Action
`ci-tests.yml` führt die Tests beider Services gegen PostgreSQL aus und weist
übersprungene Datenbanktests zurück.
