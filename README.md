# Werkmundo

Werkmundo unterstützt Handwerksbetriebe bei der Erstellung und
Verwaltung von Angeboten und Dokumenten.

Das Projekt wird auf Grundlage der vereinbarten Systemarchitektur
neu aufgebaut. Der bisherige Stand dient als fachliche Referenz
und liegt im Branch `archive/vorsemester`.

## Aktueller Stand

Werkmundo unterstützt Angebotsentwürfe, Kundenentscheidungen, Rechnungen und Katalogimporte. Das integrierte lokale Setup startet über `scripts/Start-Local.ps1`. Für den lokalen Mailtest steht Mailpit unter `http://localhost:8025` bereit.

### Auftraggeber-Services

- [Offer-Service](backend/services/offer-service/README.md) für Angebotsdaten, Positionen, Kundenentscheidungen und Prozessanbindung.
- [Invoice-Service](backend/services/invoice-service/README.md) für Rechnungsentwürfe, PDF-Dokumente und Versand.
- [Catalog-Service](backend/services/catalog-service/README.md) für Standardkatalog, Kundenimporte und Artikelsuche.

## Projektstruktur

| Ordner | Inhalt |
|---|---|
| frontend/ | Oberfläche nach MVVM mit Model, View, ViewModel und API-Client |
| backend/services/ | Benutzer-, KI-, Angebots-, Dokumenten- und Katalogservice |
| gateway/ | Gemeinsamer Einstiegspunkt für Backend-Anfragen |
| processengine/ | BPMN-Modelle, Prozesssteuerung und Service-Anbindung |
| contracts/ | Vereinbarte Schnittstellen und Datenformate |
| tests/ | Übergreifende Tests; Modultests liegen bei den jeweiligen Modulen |
| documents/ | Architektur, Zuständigkeiten und Anleitungen |
| .github/ | GitHub-Workflows und Vorlagen |

## Architektur

Das Frontend kommuniziert über einen API-Client mit dem Gateway.
Dieses leitet Anfragen an die zuständigen Services weiter.

Jeder Service verwaltet seine eigenen fachlichen Daten.
Die Process Engine koordiniert die vorgesehenen BPMN-Abläufe.
Authentifizierung und Berechtigungen werden mit Keycloak abgestimmt.

## Zusammenarbeit

Pro Aufgabe wird ein eigener Branch erstellt.
Änderungen werden per Pull Request und Review übernommen.

Die Zuständigkeiten stehen in
[documents/team-ownership.md](documents/team-ownership.md).
Eine allgemein verständliche Erklärung der Handwerker-Komponenten bietet
[documents/handwerker-squad-systemarchitektur.md](documents/handwerker-squad-systemarchitektur.md).

Die Branch-Namen und der Integrationsweg nach main werden
in den gemeinsamen Arbeitsregeln festgehalten.

## Tests und Bereitstellung

Die Backend-Prüfungen für Angebot und Rechnung laufen über `scripts/Test-Auftraggeber.ps1`. Das Frontend lässt sich mit `npm --prefix frontend run build` prüfen.

Die Schritte für Images, Portainer und Online-Abnahme stehen in der [Deployment-Anleitung](deploy/README.md).
