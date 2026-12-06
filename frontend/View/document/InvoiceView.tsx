/// <reference path="../../vite-env.d.ts" />
import "../dashboard/components/dashboard.css";
import "../offer/offerReview.css";
import { useEffect, useRef, useState } from "react";
import { FileText, UserRound } from "lucide-react";
import { Link, useParams } from "react-router-dom";
import {
  getInvoice,
  getDocumentSendAttempts,
  previewInvoiceDocument,
  generateInvoiceDocument,
  markInvoiceSent,
  prepareInvoiceSending,
  saveInvoicePositions,
  shareInvoice,
  type InvoicePositionRecord,
  type InvoiceRecord,
  type DocumentSendAttempt,
} from "../../infrastructure/api/documentApi";
import { getOffer } from "../../infrastructure/api/offerApi";
import { getCurrentUser } from "../../infrastructure/api/userApi";

const euro = new Intl.NumberFormat("de-DE", {
  style: "currency",
  currency: "EUR",
});


export function InvoiceView() {
  const { invoiceId = "" } = useParams();
  const [invoice, setInvoice] = useState<InvoiceRecord | null>(null);
  const [title, setTitle] = useState("");
  const [error, setError] = useState("");
  const [pdfUrl, setPdfUrl] = useState("");
  const [previewError, setPreviewError] = useState("");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState("");
  const [actionError, setActionError] = useState("");
  const [dirty, setDirty] = useState(false);
  const [sendAttempts, setSendAttempts] = useState<DocumentSendAttempt[]>([]);
  const [sendHistoryError, setSendHistoryError] = useState("");
  const attemptIdRef = useRef<string | null>(null);

  const editable = Boolean(invoice && !invoice.rechnungsnummer);
  const latestSendAttempt = sendAttempts[0];
  const sendInProgress = latestSendAttempt?.result === "IN_PROGRESS";

  useEffect(() => {
    let active = true;
    setInvoice(null);
    setTitle("");
    setError("");
    setSendAttempts([]);
    setSendHistoryError("");
    attemptIdRef.current = null;

    async function loadInvoice() {
      try {
        const record = await getInvoice(invoiceId);
        if (!active) return;

        setInvoice(record);
        try {
          setSendAttempts(await getDocumentSendAttempts("INVOICE", record.offerBusinessKey));
        } catch (historyError: unknown) {
          if (active) {
            setSendHistoryError(
              historyError instanceof Error
                ? `Versandhistorie konnte nicht geladen werden: ${historyError.message}`
                : "Versandhistorie konnte nicht geladen werden.",
            );
          }
        }

        const offer = await getOffer(record.offerBusinessKey).catch(() => null);
        if (active) setTitle(offer?.title || "");
      } catch {
        if (active) setError("Die Rechnung konnte nicht geladen werden.");
      }
    }

    void loadInvoice();

    return () => {
      active = false;
    };
  }, [invoiceId]);

  useEffect(() => {
    setPdfUrl("");
    setPreviewError("");
    if (!invoice || invoice.positions.length === 0) return;

    let active = true;
    let objectUrl: string | undefined;

    const loadPreview = async () => {
      try {
        const profile = await getCurrentUser();
        const pdf = await previewInvoiceDocument(invoice, {
          name: profile.companyName
            || [profile.firstName, profile.lastName].filter(Boolean).join(" "),
          address: [
            [profile.street, profile.houseNumber].filter(Boolean).join(" "),
            [profile.zipCode, profile.city].filter(Boolean).join(" "),
            profile.country,
          ].filter(Boolean).join(", "),
          email: profile.companyEmail || profile.email,
        });

        if (!active) return;
        objectUrl = URL.createObjectURL(pdf);
        setPdfUrl(objectUrl);
      } catch (failure) {
        if (active) {
          setPreviewError(
            failure instanceof Error ? failure.message : "PDF-Vorschau konnte nicht geladen werden.",
          );
        }
      }
    };

    const previewTimer = window.setTimeout(() => void loadPreview(), 350);

    return () => {
      active = false;
      window.clearTimeout(previewTimer);
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [invoice]);

  const netAmount = Number(invoice?.gesamtPreis ?? 0);
  const taxAmount = Number((netAmount * 0.19).toFixed(2));

  function changePositions(positions: InvoicePositionRecord[]) {
    setDirty(true);
    setNotice("");
    setInvoice((current) => {
      if (!current) return current;

      const recalculated = positions.map((position) => ({
        ...position,
        positionsPreis: Number(
          (Number(position.menge) * Number(position.einzelPreis)).toFixed(2),
        ),
      }));

      return {
        ...current,
        positions: recalculated,
        gesamtPreis: recalculated.reduce(
          (sum, position) => sum + Number(position.positionsPreis),
          0,
        ),
      };
    });
  }

  async function submitInvoice(send: boolean) {
    if (!invoice || busy) return;

    const positions = invoice.positions.map(
      ({ id, bezeichnung, menge, einheit, einzelPreis }) => ({
        id, bezeichnung, menge, einheit, einzelPreis,
      }),
    );

    setBusy(true);
    setActionError("");
    setNotice("");

    try {
      if (!send) {
        setInvoice(await saveInvoicePositions(invoice.id, positions));
        setDirty(false);
        setNotice("Rechnung gespeichert.");
        return;
      }

      const profile = await getCurrentUser();
      let prepared = invoice;
      if (!prepared.rechnungsnummer) {
        prepared = await prepareInvoiceSending(invoice.id, positions);
        setInvoice(prepared);
        setDirty(false);
      }

      await generateInvoiceDocument(prepared.offerBusinessKey, prepared, {
        name: profile.companyName
          || [profile.firstName, profile.lastName].filter(Boolean).join(" "),
        address: [
          [profile.street, profile.houseNumber].filter(Boolean).join(" "),
          [profile.zipCode, profile.city].filter(Boolean).join(" "),
          profile.country,
        ].filter(Boolean).join(", "),
        email: profile.companyEmail || profile.email,
      });

      const attemptId = attemptIdRef.current ?? crypto.randomUUID();
      attemptIdRef.current = attemptId;
      const attempt = await shareInvoice(prepared.offerBusinessKey, {
        attemptId,
        resend: sendAttempts.length > 0 || Boolean(invoice.sentAt),
      });
      attemptIdRef.current = null;
      setSendAttempts((current) => [
        attempt,
        ...current.filter((existing) => existing.attemptId !== attempt.attemptId),
      ]);

      if (attempt.result === "IN_PROGRESS") {
        setNotice("Der Versand läuft bereits.");
        return;
      }
      if (attempt.result === "FAILED") {
        setActionError(attempt.errorMessage || "Der Versand ist fehlgeschlagen.");
        return;
      }

      try {
        setInvoice(await markInvoiceSent(prepared.id));
        setNotice("Rechnung wurde per E-Mail versendet.");
      } catch {
        setActionError(
          "Die E-Mail wurde versendet, aber der Versandstatus konnte nicht gespeichert werden.",
        );
        setInvoice({ ...prepared, sentAt: new Date().toISOString() });
      }
    } catch (failure) {
      setActionError(
        failure instanceof Error ? failure.message : "Die Aktion ist fehlgeschlagen.",
      );
    } finally {
      setBusy(false);
    }
  }

  const customerName = [
    invoice?.kundendaten?.vorname,
    invoice?.kundendaten?.nachname,
  ].filter(Boolean).join(" ");

  return (
    <div className="dashboard-page wm-dashboard wm-offer-edit-page">
      <header className="wm-dashboard-heading">
        <div>
          <p className="wm-dashboard-kicker">Dashboard / Rechnung bearbeiten</p>
          <h1>Rechnung <span>bearbeiten</span></h1>
        </div>

        <Link className="wm-back-link" to="/dokumente?tab=rechnungen">
          Zurück zu Dokumenten
        </Link>
      </header>

      {error && (
        <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">
          {error}
        </p>
      )}

      {!invoice && !error && (
        <p className="wm-dashboard-feedback">Rechnung wird geladen …</p>
      )}

      {invoice && (
        <>
          <section className="wm-offer-meta-card">
            <span className="wm-customer-summary-icon">
              <UserRound size={20} aria-hidden="true" />
            </span>
            <span>
              <small>Kunde</small>
              <strong>{customerName || invoice.kundendaten?.email || "–"}</strong>
            </span>
            <span>
              <small>Projekt/Betreff</small>
              <strong>{title || `Rechnung ${invoice.rechnungsnummer}`}</strong>
            </span>
            <span>
              <small>Rechnungsnummer</small>
              <strong>{invoice.rechnungsnummer || "–"}</strong>
            </span>
            <span>
              <small>Datum</small>
              <strong>{new Date(invoice.createdAt).toLocaleDateString("de-DE")}</strong>
            </span>
          </section>

          <section className="wm-offer-edit-grid">
            <div className="wm-offer-lines-panel">
              <div className="wm-section-heading">
                <h2><FileText size={17} aria-hidden="true" /> Positionen</h2>
              </div>

              <div className="wm-offer-table-wrap">
                <table className="wm-offer-edit-table">
                  <thead>
                    <tr>
                      <th>Bezeichnung</th>
                      <th>Menge</th>
                      <th>Einheit</th>
                      <th>Einzelpreis</th>
                      <th>Gesamt</th>
                      <th>Aktionen</th>
                    </tr>
                  </thead>
                  <tbody>
                    {invoice.positions.map((position, index) => {
                      function update(patch: Partial<InvoicePositionRecord>) {
                        if (!invoice) return;
                        changePositions(invoice.positions.map((item, itemIndex) =>
                          itemIndex === index ? { ...item, ...patch } : item,
                        ));
                      }

                      return (
                        <tr key={position.id ?? `new-${index}`}>
                          <td>
                            <input aria-label={`Bezeichnung, Position ${index + 1}`}
                              value={position.bezeichnung} disabled={!editable || busy}
                              onChange={(event) => update({ bezeichnung: event.target.value })} />
                          </td>
                          <td>
                            <input aria-label={`Menge, Position ${index + 1}`}
                              type="number" min="0.0001" step="0.0001"
                              value={position.menge} disabled={!editable || busy}
                              onChange={(event) => update({ menge: event.target.value })} />
                          </td>
                          <td>
                            <input aria-label={`Einheit, Position ${index + 1}`}
                              value={position.einheit ?? ""} disabled={!editable || busy}
                              onChange={(event) => update({ einheit: event.target.value })} />
                          </td>
                          <td>
                            <input aria-label={`Einzelpreis, Position ${index + 1}`}
                              type="number" min="0" step="0.01"
                              value={position.einzelPreis} disabled={!editable || busy}
                              onChange={(event) => update({ einzelPreis: event.target.value })} />
                          </td>
                          <td className="wm-offer-line-total">
                            {euro.format(Number(position.positionsPreis))}
                          </td>
                          <td>
                            <button type="button" className="wm-icon-button wm-delete-position"
                              aria-label={`Position ${index + 1} entfernen`} disabled={!editable || busy}
                              onClick={() => changePositions(invoice.positions.filter((_, i) => i !== index))}>
                              ×
                            </button>
                          </td>
                        </tr>
                      );
                    })}
                    {invoice.positions.length === 0 && (
                      <tr>
                        <td className="wm-empty-cell" colSpan={6}>
                          Keine Positionen vorhanden.
                        </td>
                      </tr>
                    )}
                  </tbody>
                </table>
              </div>
              <button
                type="button"
                className="wm-add-position-link"
                disabled={!editable || busy}
                onClick={() => changePositions([
                  ...invoice.positions,
                  { bezeichnung: "", menge: 1, einheit: "", einzelPreis: 0, positionsPreis: 0 },
                ])}
              >
                + Position hinzufügen
              </button>
            </div>

            <aside className="wm-offer-preview-panel">
              <h2><FileText size={17} aria-hidden="true" /> Rechnungsvorschau</h2>

              <div className={`wm-offer-preview${pdfUrl ? " wm-offer-preview-pdf" : ""}`}>
                {pdfUrl ? (
                  <iframe title="Rechnungsvorschau" src={`${pdfUrl}#toolbar=0&view=Fit`} />
                ) : (
                  <p role={previewError ? "alert" : "status"}>
                    {previewError || (invoice.positions.length
                      ? "PDF-Vorschau wird geladen …"
                      : "Für die Vorschau ist mindestens eine Position erforderlich.")}
                  </p>
                )}
              </div>

              <div className="wm-offer-summary">
                <p><span>Netto</span><strong>{euro.format(netAmount)}</strong></p>
                <p><span>Umsatzsteuer (19 %)</span><strong>{euro.format(taxAmount)}</strong></p>
                <p className="wm-offer-grand-total">
                  <span>Gesamtbetrag</span>
                  <strong>{euro.format(netAmount + taxAmount)}</strong>
                </p>
              </div>

              {pdfUrl && (
                <a
                  className="wm-preview-download"
                  href={pdfUrl}
                  download={`Rechnung-${invoice.rechnungsnummer || "Entwurf"}.pdf`}
                >
                  PDF herunterladen
                </a>
              )}
            </aside>
          </section>
          <div className="wm-offer-edit-actions">
            <button
              type="button"
              className="wm-button wm-button-secondary"
              disabled={!editable || !dirty || busy}
              onClick={() => void submitInvoice(false)}
            >
              Rechnung speichern
            </button>

            <button
              type="button"
              className="wm-button wm-button-primary"
              disabled={busy || sendInProgress}
              onClick={() => void submitInvoice(true)}
            >
              {busy
                ? "Versand läuft …"
                : latestSendAttempt?.result === "FAILED"
                  ? "Erneut versuchen"
                  : invoice.sentAt || latestSendAttempt?.result === "SENT"
                    ? "Erneut versenden"
                    : "Rechnung versenden"}
            </button>
          </div>

          {busy && <p role="status">Versand läuft …</p>}
          {latestSendAttempt?.result === "SENT" && (
            <p role="status">
              Letzter erfolgreicher Versand an {latestSendAttempt.recipientEmail} am{" "}
              {new Date(latestSendAttempt.completedAt || latestSendAttempt.attemptedAt)
                .toLocaleString("de-DE")}.
            </p>
          )}
          {latestSendAttempt?.result === "FAILED" && (
            <p className="wm-dashboard-error" role="alert">
              Letzter Versandversuch am {new Date(latestSendAttempt.attemptedAt).toLocaleString("de-DE")}{" "}
              an {latestSendAttempt.recipientEmail} fehlgeschlagen:{" "}
              {latestSendAttempt.errorMessage || "Unbekannter Fehler."}
            </p>
          )}
          {sendInProgress && !busy && <p role="status">Versand läuft bereits …</p>}
          {sendHistoryError && <p className="wm-dashboard-error" role="alert">{sendHistoryError}</p>}
          {notice && <p role="status">{notice}</p>}
          {actionError && <p className="wm-dashboard-error" role="alert">{actionError}</p>}
        </>
      )}
    </div>
  );
}