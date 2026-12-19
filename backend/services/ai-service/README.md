# ai-service (Werkmundo · Squad Handwerker)

Der ai-service wandelt die Spracheingabe eines Handwerkers in strukturierte Angebotspositionen um.
Er ist der neu strukturierte AI-Service aus dem alten Projekt `CraftVoice/backend/services/ai-service`,
angepasst an die Systemarchitektur und die Zielstruktur aus Issue #29 (Issue #39 „AI-Service anpassen“).

- **Zustandslos**, keine eigene Datenbank
- Aufruf durch die **Process Engine** (HTTP-Connector) → Antwort per Message `ergebnisKI`
- Läuft **lokal ohne Keys**: ohne `MEGALLM_API_KEY` kommt ein Stub-Ergebnis, statt des catalog-service wird ein Mock-Katalog genutzt

---

## Schnellstart (lokal)

Voraussetzung: nur **Docker** (Java/Maven werden nicht lokal gebraucht).

```bash
cd backend/services/ai-service
docker compose up --build -d
../../../documents/ai-service/beispiele/test-lokal.sh
```

| Was | URL |
|---|---|
| Health | http://localhost:8086/q/health |
| Analyse synchron (zum Testen) | `POST http://localhost:8086/ai/analyze` |
| Analyse für die Process Engine | `POST http://localhost:8086/ai/process` |

Mit echter KI: `cp .env.example .env`, `MEGALLM_API_KEY=...` eintragen, `docker compose up -d` neu starten.

Stoppen: `docker compose down`

### Alternative: mit Java 21 (Hot-Reload)

```bash
./mvnw quarkus:dev      # startet auf Port 8086
./mvnw test             # 72 Tests
```

Ohne lokales Java laufen die Tests auch per Docker:

```bash
docker run --rm -v "$PWD":/app -v ai-service-m2:/root/.m2 -w /app maven:3.9-eclipse-temurin-21 mvn -B test
```

---

## Ablauf

```text
Frontend → offer-service → Process Engine ──POST /ai/process──▶ ai-service
                                ▲                                   │ 202 sofort
                                │                                   ▼ (Hintergrund)
                                │                        LLM-Call 1: Sprachschnipsel → Positionen
                                │                        LLM-Call 2: je Material → Katalogprodukt
                                └──── POST /engine-rest/message ────┘
                                      messageName = ergebnisKI, businessKey
```

- **LLM-Call 1 (Extraktion):** Sprachschnipsel + Vorlage (bzw. bestehende Positionen + Korrektur) → `leistungen`, `material`, `notizen`, `korrekturvorschlaege`, `geschaetzteArbeitsdauerStunden`
- **LLM-Call 2 (Produktauswahl):** pro Materialposition Kandidaten aus dem Katalog suchen, das LLM wählt genau einen oder `KEIN_TREFFER` → `katalogProduktId`
- **Datenschutz:** Preise gehen nie an die KI. Der offer-service ergänzt sie über die `katalogProduktId`.
- **Fallbacks:** ohne LLM / bei LLM-Fehler → Stub (Call 1) bzw. Top-Suchtreffer (Call 2); Modell-Fallback `gemini-3-flash-preview` → Liste aus `MEGALLM_MODEL_FALLBACK` (kommagetrennt, auch Nicht-Gemini-Modelle).

Schnittstellen als JSON-Schema: [contracts/ai/AiAnalysisRequest.json](../../../contracts/ai/AiAnalysisRequest.json),
[contracts/ai/AiAnalysisResult.json](../../../contracts/ai/AiAnalysisResult.json),
[contracts/workflow/ErgebnisKiMessage.json](../../../contracts/workflow/ErgebnisKiMessage.json)
(liegen im Repo-Ordner `contracts/`, nicht mehr im Service).

---

## Struktur

Gleiche Ordnerstruktur wie die Services von Team 2 (catalog-, invoice-, offer-service), siehe Issue #244:
`Dockerfile.build` im Service-Root, `src/main/docker/Dockerfile.jvm`, Code in `api / application / domain / infrastructure`:

```text
ai-service/
├── pom.xml, mvnw, Dockerfile.build, docker-compose.yml, .env.example
└── src/main/java/de/werkmundo/ai/
    ├── api/                   REST: AiAnalysisResource, Exception-Mapper
    │   └── dto/               AiAnalysisRequest, AcceptedResponse, ErrorResponse
    ├── application/           AnalyzeVoiceInputUseCase (Call 1 → Call 2 → Engine)
    │   │                      LlmCall1Generator, Call1PromptBuilder, ErgebnisKiParser,
    │   │                      Call2Selector, Call2PromptBuilder, Call2AnswerParser,
    │   │                      StubResultGenerator, PromptTemplates, LlmException
    │   └── port/              LlmPort, CatalogSearchPort, WorkflowNotifier (Interfaces)
    ├── domain/                AnalyseAuftrag, ProcessType, Vorlage, Angebotspositionen,
    │                          Position, ErgebnisKi, ProduktKandidat
    └── infrastructure/
        ├── llm/               MegaLlmAdapter (Retry, Modell-Fallback), MegaLlmClient
        ├── catalog/           MockCatalogSearch, RestCatalogSearch, Auswahl per Config
        ├── processengine/     CamundaWorkflowNotifier, CamundaMessageClient
        └── auth/              TechnicalTokenFilter (Keycloak client_credentials, optional)
src/main/docker/Dockerfile.jvm   Image aus fertigem target/ (nach mvn package)
src/main/resources/
    ├── application.properties
    ├── prompts/               System-Prompts als Textdateien (ohne Java änderbar)
    └── mock/catalog-mock.json
```

Abhängigkeiten zeigen nur nach innen: `api → application → domain`, `infrastructure → application/domain`.
Die application-Schicht kennt weder MegaLLM noch Camunda noch REST-Clients – nur die Ports.

---

## Konfiguration

Alles per Env-Variable (Vorlage: [.env.example](.env.example)). Wichtigste Werte:

| Variable | Default (lokal) | Bedeutung |
|---|---|---|
| `HTTP_PORT` | `8086` | Port (8081–8085 und 8090 belegt das lokale Setup) |
| `MEGALLM_API_KEY` | leer → Stub | API-Key für MegaLLM, **nie committen** |
| `MEGALLM_MODEL` / `MEGALLM_MODEL_FALLBACK` | `gemini-3-flash-preview` / `gemini-3.6-flash,gemini-3.5-flash,claude-haiku-4-5-20251001,gpt-4o,deepseek-v4.1-flash` | Modellwahl |
| `CATALOG_MOCK_ENABLED` | `true` | `false` = echter catalog-service |
| `CATALOG_SERVICE_URL` | `http://localhost:8083` | catalog-service |
| `CAMUNDA_ENGINE_URL` | `http://localhost:8085/engine-rest` | Process Engine |
| `AI_SECURITY_ENABLED` + `AI_AUTH_POLICY=process-engine` | aus / `permit` | eingehende Aufrufe nur mit Keycloak-Token (Rolle `process-engine`) |
| `AI_TECHNICAL_TOKEN_ENABLED` + `AI_SERVICE_OIDC_SECRET` | aus | technisches Token für Process Engine / catalog-service |

Die Online-Konfiguration (Sicherheit, technisches Token) ist vorbereitet, aber laut Issue #39 erst Ziel eines späteren Sprints.

---

## Weitere Dokumente

Dokumentation und Beispiel-Payloads liegen (wie bei den anderen Services) nicht im Service-Ordner, sondern unter `documents/ai-service/`.


- [docs/UMSETZUNG-ISSUE-29.md](../../../documents/ai-service/UMSETZUNG-ISSUE-29.md) – jeder TODO-Kommentar aus der Zielstruktur und wie er erledigt wurde
- [docs/OFFENE-PUNKTE.md](../../../documents/ai-service/OFFENE-PUNKTE.md) – Abstimmungen mit den anderen Squads
- [docs/LOKALES-SETUP.md](../../../documents/ai-service/LOKALES-SETUP.md) – Einbindung in `local-setup/docker-compose.local.yml` (Issue #40)
- [docs/referenz/](../../../documents/ai-service/referenz/) – Modellwahl, Datenvertrag und KI-Übersicht aus dem Vorsemester (Stand alter Code)
