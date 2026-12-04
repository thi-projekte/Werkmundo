import { useState, useEffect } from "react";
import "./HomeView.css";
import { Mic, Pause } from "lucide-react";
import { useLocation, useNavigate } from "react-router-dom";
import {
  MAX_RECORDING_MS,
  useVoiceInput,
} from "../../../ViewModel/voice/legacy/useVoiceInput";
import { createOffer, saveOfferDraft } from "../../../infrastructure/api/offerApi";
import { getCustomers, type CustomerProfile } from "../../../infrastructure/api/userApi";
import { ArrowRight, RotateCcw, UserPlus } from "lucide-react";
import { CustomerPicker } from "./CustomerPicker";

const formatTime = (ms: number) => {
  const totalSeconds = Math.floor(ms / 1000);
  const minutes = String(Math.floor(totalSeconds / 60)).padStart(2, "0");
  const seconds = String(totalSeconds % 60).padStart(2, "0");
  return `${minutes}:${seconds}`;
};

export const HomeView = () => {
  const location = useLocation();
  const initialRouteState = location.state;
  const initialMode =
    initialRouteState &&
    typeof initialRouteState === "object" &&
    "mode" in initialRouteState &&
    initialRouteState.mode === "text"
      ? "text"
      : "voice";
  const initialTranscript =
    initialRouteState &&
    typeof initialRouteState === "object" &&
    "transcript" in initialRouteState &&
    typeof initialRouteState.transcript === "string"
      ? initialRouteState.transcript
      : "";
  const initialCustomerId =
    initialRouteState &&
    typeof initialRouteState === "object" &&
    "customerId" in initialRouteState &&
    typeof initialRouteState.customerId === "number"
      ? initialRouteState.customerId
      : null;
  const initialSaveAsDraft =
    initialRouteState &&
    typeof initialRouteState === "object" &&
    "saveAsDraft" in initialRouteState &&
    initialRouteState.saveAsDraft === true;

  // Kunden werden aus dem user-service geladen (GET /customers).
  const [customers, setCustomers] = useState<CustomerProfile[]>([]);
  const [customersLoading, setCustomersLoading] = useState(true);
  const [customersError, setCustomersError] = useState<string | null>(null);

  const [mode, setMode] = useState<"voice" | "text">(initialMode);
  const [selectedCustomer, setSelectedCustomer] = useState<number | null>(
    initialCustomerId,
  );
  const [saveAsDraft, setSaveAsDraft] = useState(initialSaveAsDraft);
  const [draftTitle, setDraftTitle] = useState("");
  const [isTranscribing, setIsTranscribing] = useState(false);
  const [transcribeError, setTranscribeError] = useState<string | null>(null);
  // true, solange im Textfeld der erkannte Text einer Sprachaufnahme steht
  const [fromVoice, setFromVoice] = useState(false);

  const {
    volume,
    toggle,
    audioUrl,
    elapsedMs,
    limitReached,
    transcript,
    setTranscript,
    state,
    reset,
    finalizeRecording,
    transcribeAudio,
  } = useVoiceInput();

  const navigate = useNavigate();
  useEffect(() => {
    if (initialTranscript) setTranscript(initialTranscript);
  }, [initialTranscript, setTranscript]);
  const [customerError, setCustomerError] = useState(false);
  const [textError, setTextError] = useState(false);
  const [titleError, setTitleError] = useState(false);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      try {
        const data = await getCustomers();
        if (!cancelled) setCustomers(data);
      } catch (err) {
        if (!cancelled) {
          const message =
            err instanceof Error ? err.message : "Unbekannter Fehler";
          setCustomersError(`Kunden konnten nicht geladen werden: ${message}`);
        }
      } finally {
        if (!cancelled) setCustomersLoading(false);
      }
    })();
    return () => {
      cancelled = true;
    };
  }, []);

  /**
   * Erstellt das Angebot im offer-service (startet damit den PE-/KI-Flow) und
   * navigiert anschließend zur Laden-Seite, die per Polling auf das KI-Ergebnis
   * wartet und dann den businessKey an /review weiterreicht.
   */
  const erstelleAngebotUndWeiter = async (
    customerId: number,
    speechSnippet: string,
  ) => {
    const offer = await createOffer({
      customerId: String(customerId),
      speechSnippet,
      title: draftTitle.trim(),
    });
    navigate(`/angebote/${encodeURIComponent(offer.businessKey)}/bearbeiten`, {
      state: {
        businessKey: offer.businessKey,
        offerId: offer.id,
      },
    });
  };

  const speichereEntwurf = async (speechSnippet: string) => {
    await saveOfferDraft({
      title: draftTitle.trim(),
      speechSnippet,
    });
    navigate("/dashboard", {
      state: { notice: "Dein Entwurf wurde gespeichert." },
    });
  };

  const handleVoiceWeiter = async () => {
    const hasDestination = !!selectedCustomer || saveAsDraft;
    const hasTitle = !!draftTitle.trim();
    setCustomerError(!hasDestination);
    setTitleError(!hasTitle);
    if (!hasDestination || !hasTitle) return;

    finalizeRecording();
    setTranscribeError(null);
    setIsTranscribing(true);

    try {
      const speechSnippet = await transcribeAudio();
      // Erkannten Text erst zeigen und korrigieren lassen: Bei leiser oder verrauschter
      // Aufnahme verhört sich die Spracherkennung, und ein falsches Wort führt sonst
      // unbemerkt zu falschen Positionen. Die Aufnahme ist danach abgeschlossen.
      reset();
      setTranscript(speechSnippet);
      setFromVoice(true);
      setTextError(false);
      setMode("text");
    } catch (err) {
      const message = err instanceof Error ? err.message : "Unbekannter Fehler";
      setTranscribeError(`Sprache konnte nicht erkannt werden: ${message}`);
    } finally {
      setIsTranscribing(false);
    }
  };

  const handleTextWeiter = async () => {
    const hasDestination = !!selectedCustomer || saveAsDraft;
    const hasText = !!transcript.trim();
    const hasTitle = !!draftTitle.trim();
    setCustomerError(!hasDestination);
    setTextError(!hasText);
    setTitleError(!hasTitle);
    if (!hasDestination || !hasText || !hasTitle) return;

    setTranscribeError(null);
    setIsTranscribing(true);

    try {
      if (saveAsDraft) {
        await speichereEntwurf(transcript);
      } else if (selectedCustomer !== null) {
        await erstelleAngebotUndWeiter(selectedCustomer, transcript);
      }
    } catch (err) {
      const message = err instanceof Error ? err.message : "Unbekannter Fehler";
      setTranscribeError(`Angebot konnte nicht erstellt werden: ${message}`);
    } finally {
      setIsTranscribing(false);
    }
  };

  const titleField = (
    <div className="wm-field">
      <label htmlFor="wm-draft-title">
        Titel Entwurf
        <span className="wm-required" aria-hidden="true">*</span>
      </label>
      <input
        id="wm-draft-title"
        className="wm-input"
        type="text"
        required
        aria-required="true"
        aria-invalid={titleError}
        aria-describedby={titleError ? "wm-draft-title-error" : undefined}
        placeholder="z. B. Badsanierung Familie Müller"
        maxLength={255}
        value={draftTitle}
        onChange={(event) => {
          setDraftTitle(event.target.value);
          if (event.target.value.trim()) setTitleError(false);
        }}
      />
      {titleError && (
        <p id="wm-draft-title-error" className="wm-field-error" role="alert">
          Bitte gib einen Titel ein.
        </p>
      )}
    </div>
  );

  return (
    <div className="dashboard-page wm-dashboard wm-recording-dashboard">
      <header className="wm-dashboard-heading">
        <div>
          <h1>Willkommen <span>zurück!</span></h1>
        </div>
      </header>

      <section className="wm-offer-composer" aria-labelledby="wm-offer-title">
        <div className="wm-offer-intro">
          <div className="wm-offer-icon" aria-hidden="true">
            <Mic size={22} />
          </div>
          <div>
            <h2 id="wm-offer-title">Neues Angebot erstellen</h2>
            <p>Beschreibe deinen Auftrag. Wir erstellen dir daraus einen Angebotsentwurf.</p>
          </div>
        </div>

        <div className="wm-field wm-customer-field">
          <label htmlFor="wm-customer-select">
            Kunde
            <span className="wm-required" aria-hidden="true">*</span>
          </label>
          <div className="wm-customer-select-controls">
            <CustomerPicker
              id="wm-customer-select"
              customers={customers}
              loading={customersLoading}
              invalid={customerError}
              value={saveAsDraft ? "draft" : selectedCustomer}
              onChange={(value) => {
                setSaveAsDraft(value === "draft");
                setSelectedCustomer(typeof value === "number" ? value : null);
                setCustomerError(false);
              }}
            />
            <button
              className="wm-add-customer"
              type="button"
              onClick={() => navigate("/kunden/neu")}
            >
              <UserPlus size={16} aria-hidden="true" />
              Kunde anlegen
            </button>
          </div>
          {customersError && (
            <p className="wm-field-error" role="alert">
              {customersError}
            </p>
          )}
          {customerError && (
            <p className="wm-field-error" role="alert">
              Bitte wähle einen Kunden aus oder speichere ohne Kunden als Entwurf.
            </p>
          )}
        </div>

        <div className="wm-offer-mode" role="group" aria-label="Eingabemethode">
          <button
            type="button"
            className={mode === "voice" ? "is-active" : ""}
            aria-pressed={mode === "voice"}
            onClick={() => {
              setMode("voice");
              setFromVoice(false);
            }}
          >
            Sprache
          </button>
          <button
            type="button"
            className={mode === "text" ? "is-active" : ""}
            aria-pressed={mode === "text"}
            onClick={() => setMode("text")}
          >
            Text
          </button>
        </div>

        {mode === "voice" && state !== "review" && (
          <div className={`wm-mic-stage ${state === "recording" ? "is-recording" : ""}`}>
            <button
              className="wm-mic-trigger"
              type="button"
              onClick={toggle}
              aria-label={state === "recording" ? "Aufnahme pausieren" : "Aufnahme starten"}
              style={{ transform: `scale(${1 + volume / 500})` }}
            >
              {state === "recording" ? (
                <Pause size={48} strokeWidth={1.6} aria-hidden="true" />
              ) : (
                <Mic size={48} strokeWidth={1.6} aria-hidden="true" />
              )}
            </button>
            <p>
              {state === "recording"
                ? "Ich höre zu … Tippe auf || um die Aufnahme zu pausieren."
                : "Tippe auf das Mikrofon, um deine Aufnahme zu starten."}
            </p>
            {state === "recording" && (
              <p className="wm-recording-timer" aria-live="off">
                {formatTime(elapsedMs)} / {formatTime(MAX_RECORDING_MS)}
              </p>
            )}
            {state === "recording" && (
              <button className="wm-stop-recording" type="button" onClick={toggle}>
                Aufnahme beenden
              </button>
            )}
          </div>
        )}

        {mode === "voice" && state === "review" && (
          <div className="wm-recording-review">
            {titleField}
            <div className="wm-review-mic" aria-hidden="true">
              <Mic size={48} strokeWidth={1.6} />
            </div>
            <div className="wm-audio-player">
              {audioUrl ? (
                <audio controls src={audioUrl} aria-label="Aufnahme abspielen" />
              ) : (
                <p>Keine Aufnahme vorhanden.</p>
              )}
            </div>
            <p className="wm-recording-timer">
              {formatTime(elapsedMs)} / {formatTime(MAX_RECORDING_MS)}
            </p>
            {limitReached && (
              <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">
                Die maximale Aufnahmelänge von 20 Minuten ist erreicht.
              </p>
            )}
            {transcribeError && (
              <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">
                {transcribeError}
              </p>
            )}
            <div className="wm-capture-actions">
              <button
                className="wm-capture-retry"
                type="button"
                onClick={reset}
                disabled={isTranscribing}
              >
                <RotateCcw size={16} aria-hidden="true" />
                Neu aufnehmen
              </button>
              <button
                className="wm-capture-resume"
                type="button"
                onClick={toggle}
                disabled={isTranscribing || limitReached}
              >
                <Mic size={16} aria-hidden="true" />
                Aufnahme fortsetzen
              </button>
              <button
                className="wm-capture-next"
                type="button"
                onClick={handleVoiceWeiter}
                disabled={isTranscribing}
              >
                {isTranscribing ? (
                  "Sprache wird erkannt …"
                ) : (
                  <>
                    <ArrowRight size={16} aria-hidden="true" />
                    Weiter
                  </>
                )}
              </button>
            </div>
          </div>
        )}

        {mode === "text" && (
          <div className="wm-dashboard-text">
            {titleField}
            <div className="wm-field">
              <label htmlFor="wm-offer-text">
                {fromVoice ? "Erkannter Text" : "Auftrag beschreiben"}
                <span className="wm-required" aria-hidden="true">*</span>
              </label>
              {fromVoice && (
                <p className="wm-field-hint" id="wm-offer-text-hint">
                  Bitte prüfen: Stimmen Mengen und Artikel? Korrigiere falsch
                  verstandene Wörter, bevor das Angebot erstellt wird.
                </p>
              )}
              <textarea
                id="wm-offer-text"
                className="wm-input wm-textarea"
                required
                aria-required="true"
                aria-invalid={textError}
                aria-describedby={fromVoice ? "wm-offer-text-hint" : undefined}
                placeholder="Was soll gemacht werden? z. B. Bad 8 m² fliesen, alte Fliesen entfernen, Material inklusive."
                value={transcript}
                onChange={(event) => {
                  setTranscript(event.target.value);
                  if (event.target.value.trim()) setTextError(false);
                }}
              />
              {textError && (
                <p className="wm-field-error" role="alert">
                  Bitte beschreibe den Auftrag zuerst.
                </p>
              )}
            </div>
            {transcribeError && (
              <p className="wm-field-error" role="alert">
                {transcribeError}
              </p>
            )}
            <button
              className="wm-submit"
              type="button"
              disabled={isTranscribing}
              onClick={handleTextWeiter}
            >
              {isTranscribing ? "Angebot wird erstellt …" : "Angebot erstellen"}
            </button>
          </div>
        )}
      </section>
    </div>
  );
};
