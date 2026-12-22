# Werkmundo

Werkmundo unterstützt Handwerksbetriebe bei der Erstellung und
Verwaltung von Angeboten und Dokumenten.

Das Projekt wurde auf Grundlage der vereinbarten Systemarchitektur
neu aufgebaut. Der Stand aus dem Vorsemester dient als fachliche Referenz
und liegt im Branch `archive/vorsemester`.

## Aktueller Stand

Werkmundo unterstützt Angebotsentwürfe per Spracheingabe, Kundenentscheidungen, Rechnungen, Kundenverwaltung und Katalogimporte. Angebote und Rechnungen werden als PDF erzeugt und per E-Mail versendet. Die Online-Version ist unter https://werkmundo.winfprojekt.de erreichbar.

### Handwerker-Services

- [User-Service](backend/services/user-service/README.md) für Registrierung, Profil-, Unternehmens- und Kundendaten.
- [AI-Service](backend/services/ai-service/README.md) für die Umwandlung von Spracheingaben in Angebotspositionen und die Produktauswahl.

### Auftraggeber-Services

- [Offer-Service](backend/services/offer-service/README.md) für Angebotsdaten, Positionen, Kundenentscheidungen und Prozessanbindung.
- [Invoice-Service](backend/services/invoice-service/README.md) für Rechnungsentwürfe, PDF-Dokumente und Versand.
- [Catalog-Service](backend/services/catalog-service/README.md) für Standardkatalog, Kundenimporte und Artikelsuche.

### Prozesse

- [Process Engine](processengine/README.md) für die BPMN-Abläufe von der Angebotserstellung bis zur Rechnungsstellung.
- [Service-Vertrag](contracts/service-contract/SERVICE-CONTRACT.md) für Endpunkte, Nachrichten und Datenformate zwischen Process Engine und Services.

## Lokaler Start

Benötigt wird Docker Desktop mit Docker Compose ab Version 2.24.4.
Das integrierte Setup startet im Hauptordner über:

```powershell
.\Start-Local.cmd
```

| Adresse | Inhalt |
|---|---|
| http://localhost:5173 | Frontend |
| http://localhost:8025 | Mailpit für den lokalen Mailtest |
| http://localhost:8090 | Lokaler Keycloak für die Admin-Anbindung des User-Service |

Der Login läuft auch lokal über den gemeinsamen Online-Keycloak.
Ohne `MEGALLM_API_KEY` liefert der AI-Service nur ein Beispielergebnis.
Die Process Engine wird lokal nicht automatisch mitgestartet.

Startoptionen, Ports und Grenzen stehen in der
[Anleitung zum lokalen Gesamt-Setup](local-setup/INTEGRATED-SETUP.md).

## Projektstruktur

| Ordner | Inhalt |
|---|---|
| frontend/ | Oberfläche nach MVVM mit Model, View, ViewModel und API-Client |
| backend/services/ | Benutzer-, KI-, Angebots-, Rechnungs- und Katalogservice |
| gateway/ | Gemeinsamer Einstiegspunkt für Backend-Anfragen |
| processengine/ | BPMN-Modelle, Prozesssteuerung und Service-Anbindung |
| contracts/ | Vereinbarte Schnittstellen, Datenformate und Process API |
| local-setup/ | Docker-Compose-Dateien und Konfiguration für den lokalen Start |
| deploy/ | Portainer-Stack, Keycloak-Realm und Nginx für die Online-Version |
| scripts/ | Skripte für lokalen Start und Backend-Prüfungen |
| documents/ | Architektur, Zuständigkeiten, Anleitungen, UI-Entwürfe und Protokolle |
| .github/ | GitHub-Workflows und Vorlagen |

## Architektur

Das Frontend kommuniziert über einen API-Client mit dem Gateway.
Dieses leitet Anfragen an die zuständigen Services weiter.

Jeder Service verwaltet seine eigenen fachlichen Daten.
Der AI-Service arbeitet ohne eigene Datenbank.
Die Process Engine koordiniert die BPMN-Abläufe und ruft die Services
über die Process API auf.
Authentifizierung und Berechtigungen laufen über Keycloak.

Backend und Gateway basieren auf Quarkus, das Frontend auf React und Vite.
Eine Übersicht bietet die
[Systemarchitektur](documents/Systemarchitektur.pdf).

## Zusammenarbeit

Pro Aufgabe wird ein eigener Branch erstellt.
Änderungen werden per Pull Request und Review übernommen.

Die Zuständigkeiten stehen in
[documents/team-ownership.md](documents/team-ownership.md).
Eine allgemein verständliche Erklärung der Handwerker-Komponenten bietet
[documents/handwerker-squad-systemarchitektur (Laura).md](<documents/handwerker-squad-systemarchitektur (Laura).md>).

Die Branch-Namen und der Integrationsweg nach main sind
im [GitHub-Kurzleitfaden](documents/GitHub_Kurzleitfaden.docx) festgehalten.

## Tests und Bereitstellung

Modultests liegen bei den jeweiligen Modulen. Bei jedem Pull Request prüft GitHub Actions die Backend-Services, das Gateway und den Frontend-Build.

Lokal laufen die Backend-Prüfungen für Angebot und Rechnung über `scripts/Test-Auftraggeber.ps1`. Dafür werden Java 25 und Docker benötigt. Das Frontend lässt sich nach `npm --prefix frontend ci` mit `npm --prefix frontend run build` prüfen.

Nach einem Merge auf `main` baut der Workflow *Deploy-Images* die Images für die Online-Version.

Die Schritte für Images, Portainer und Online-Abnahme stehen in der [Deployment-Anleitung](deploy/README.md).
