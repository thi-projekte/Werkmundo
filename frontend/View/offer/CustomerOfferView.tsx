/// <reference path="../../vite-env.d.ts" />
import { useEffect, useState } from "react";
import { Link, useLocation, useNavigate, useParams } from "react-router-dom";
import "../dashboard/components/dashboard.css";
import "./offerReview.css";
import { FileText, Download } from "lucide-react";
import { WerkmundoFooter } from "../shared/WerkmundoShell";
import wordmark from "../../shared/assets/schriftzug-weiss.svg";

type Decision = "angenommen" | "abgelehnt" | "aenderung_gewuenscht";

type PublicOffer = {
  offerNumber?: string;
  title?: string;
  status: string;
  companyEmail?: string | null;
  companyPhoneNumber?: string | null;
  positions: {
    bezeichnung: string;
    menge: string;
    einheit?: string;
    positionsPreis?: number | null;
  }[];
};

const decisionStatus: Record<Decision, string> = {
  angenommen: "ANGENOMMEN",
  abgelehnt: "ABGELEHNT",
  aenderung_gewuenscht: "AENDERUNG_GEWUENSCHT",
};

const confirmation: Record<string, string> = {
  ANGENOMMEN: "Sie haben das Angebot angenommen.",
  ABGELEHNT: "Sie haben das Angebot abgelehnt.",
  AENDERUNG_GEWUENSCHT: "Ihr Änderungswunsch wurde vermerkt.",
  ERSETZT: "Dieses Angebot wurde durch ein neues Angebot ersetzt. Eine Entscheidung ist hier nicht mehr möglich.",
};

export function CustomerOfferView({ contact = false }: { contact?: boolean }) {
  const { token } = useParams();
  const { search } = useLocation();
  const navigate = useNavigate();
  const [offer, setOffer] = useState<PublicOffer | null>(null);
  const [loadError, setLoadError] = useState("");
  const [submitError, setSubmitError] = useState("");
  const [rejecting, setRejecting] = useState(false);
  const [comment, setComment] = useState("");
  const [sending, setSending] = useState(false);

  const encodedToken = encodeURIComponent(token ?? "");
  const offerPath = `/angebote/annahme/${encodedToken}`;
  const apiPath = `/svc/offer${offerPath}`;
  const pdfKey = new URLSearchParams(search).get("pdf");
  const pdfUrl = pdfKey
    ? `/svc/invoice/documents/offer-pdfs/${encodeURIComponent(pdfKey)}`
    : undefined;
  const contactPath = `${offerPath}/kontakt${search}`;

  useEffect(() => {
    const controller = new AbortController();
    setOffer(null);
    setLoadError("");

    async function loadOffer() {
      try {
        const response = await fetch(apiPath, {
          signal: controller.signal,
          cache: "no-store",
        });

        if (!response.ok) throw new Error();

        const result: PublicOffer = await response.json();
        if (!controller.signal.aborted) setOffer(result);
      } catch {
        if (!controller.signal.aborted) {
          setLoadError("Dieses Angebot ist über den Link derzeit nicht verfügbar.");
        }
      }
    }

    void loadOffer();
    return () => controller.abort();
  }, [apiPath]);

  async function submitDecision(entscheidung: Decision) {
    if (!offer || offer.status !== "VERSENDET" || sending) return;

    setSending(true);
    setSubmitError("");

    try {
      const response = await fetch(apiPath, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          entscheidung,
          ...(entscheidung === "abgelehnt" && comment.trim()
            ? { kommentar: comment.trim() }
            : {}),
        }),
      });

      if (!response.ok) {
        throw new Error(
          response.status === 409
            ? "Das Angebot kann nicht mehr beantwortet werden. Bitte laden Sie die Seite neu."
            : "Ihre Antwort konnte nicht gespeichert werden.",
        );
      }

      setOffer({ ...offer, status: decisionStatus[entscheidung] });
      if (entscheidung === "aenderung_gewuenscht") navigate(contactPath);
    } catch (failure: unknown) {
      setSubmitError(
        failure instanceof Error ? failure.message : "Ihre Antwort konnte nicht gespeichert werden.",
      );
    } finally {
      setSending(false);
    }
  }

  return (
    <div className="werkmundo wm-public-offer-page">
      <header className="wm-public-offer-brand">
        <img src={wordmark} alt="Werkmundo" />
        <span>HANDWERK. EINFACHER GEMACHT.</span>
      </header>

      <main className="wm-customer-offer">
        <h1 className="wm-public-offer-title">
          {contact ? "Änderungswunsch" : "Ihr Angebot"}
        </h1>

      {loadError && <p role="alert">{loadError}</p>}
      {!offer && !loadError && <p role="status">Angebot wird geladen …</p>}

      {offer && (
        <div className={contact ? "wm-customer-offer-grid is-contact" : "wm-customer-offer-grid"}>
          <section className="wm-offer-lines-panel wm-customer-offer-decision">
            <h2>{contact ? "Kontakt zum Handwerksbetrieb" : offer.title || "Angebot"}</h2>

            {contact ? (
              <>
                <p>{confirmation[offer.status]}</p>
                <p>Bitte besprechen Sie die gewünschten Änderungen direkt mit dem Handwerksbetrieb.</p>
                <div className="wm-customer-offer-contact">
                    {offer.companyEmail && (
                        <a className="wm-button wm-button-primary" href={`mailto:${offer.companyEmail}`}>
                        E-Mail schreiben
                        </a>
                    )}

                    {offer.companyPhoneNumber && (
                        <a
                        className="wm-button wm-button-secondary"
                        href={`tel:${offer.companyPhoneNumber.replace(/[^\d+]/g, "")}`}
                        >
                        {offer.companyPhoneNumber}
                        </a>
                    )}

                    {!offer.companyEmail && !offer.companyPhoneNumber && (
                        <p>Für dieses Angebot sind keine geschäftlichen Kontaktdaten hinterlegt.</p>
                    )}
                    </div>
                <Link to={offerPath + search}>Zurück zum Angebot</Link>
              </>
            ) : offer.status !== "VERSENDET" ? (
              <>
                <p role="status">{confirmation[offer.status] ?? "Das Angebot wurde beantwortet."}</p>
                {offer.status === "AENDERUNG_GEWUENSCHT" && (
                  <Link to={contactPath}>Zur Kontaktseite</Link>
                )}
              </>
            ) : (
              <>
                <p>Vielen Dank für Ihr Interesse. Hier finden Sie Ihr Angebot.</p>
                <p>
                  Bitte prüfen Sie das Dokument. Sie können das Angebot annehmen, eine
                  Änderung wünschen oder es ablehnen.
                </p>

                <div className="wm-customer-offer-actions">
                  <button className="wm-button wm-button-primary" type="button"
                    disabled={sending} onClick={() => void submitDecision("angenommen")}>
                    Angebot annehmen
                  </button>
                  <button className="wm-button wm-button-secondary" type="button"
                    disabled={sending} onClick={() => void submitDecision("aenderung_gewuenscht")}>
                    Änderung wünschen
                  </button>
                  <button className="wm-button wm-button-secondary" type="button"
                    disabled={sending} onClick={() => setRejecting(true)}>
                    Angebot ablehnen
                  </button>
                </div>

                {rejecting && (
                  <form onSubmit={(event) => {
                    event.preventDefault();
                    void submitDecision("abgelehnt");
                  }}>
                    <label htmlFor="offer-rejection-comment">Kommentar (optional)</label>
                    <textarea
                      id="offer-rejection-comment"
                      maxLength={200}
                      rows={4}
                      value={comment}
                      onChange={(event) => setComment(event.target.value)}
                    />
                    <div className="wm-customer-offer-actions">
                      <button className="wm-button wm-button-secondary" type="button"
                        disabled={sending} onClick={() => setRejecting(false)}>
                        Abbrechen
                      </button>
                      <button className="wm-button wm-button-primary" type="submit"
                        disabled={sending}>
                        Ablehnung bestätigen
                      </button>
                    </div>
                  </form>
                )}

                {submitError && <p role="alert">{submitError}</p>}
              </>
            )}
          </section>

          {!contact && (
            <section
              className="wm-offer-preview-panel wm-customer-offer-preview"
              aria-labelledby="wm-public-offer-document"
            >
              <h2 id="wm-public-offer-document">
                <FileText size={20} aria-hidden="true" />
                Angebot
              </h2>

              {pdfUrl ? (
                <>
                  <div className="wm-offer-preview wm-offer-preview-pdf wm-public-offer-pdf">
                    <iframe
                      src={`${pdfUrl}#toolbar=0&navpanes=0&view=Fit`}
                      title="Versendetes Angebots-PDF"
                      referrerPolicy="no-referrer"
                    />
                  </div>

                  <a
                    className="wm-preview-download"
                    href={pdfUrl}
                    download={offer.offerNumber ? `${offer.offerNumber}.pdf` : "Angebot.pdf"}
                  >
                    <Download size={16} aria-hidden="true" />
                    PDF herunterladen
                  </a>
                </>
              ) : (
                <p>Für diesen Link ist keine Online-Vorschau hinterlegt. Bitte verwenden Sie die PDF-Datei, die Ihnen zusammen mit dem Link zugesendet wurde.</p>
              )}
            </section>
          )}
        </div>
      )}
    </main>
  <WerkmundoFooter />
  </div>
  );
}