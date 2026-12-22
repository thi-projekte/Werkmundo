import { CashDiscountFields } from "./CashDiscountFields";
import { cashDiscountSummary } from "../../Model/document/cashDiscount";
import { discountAmount, discountLabel, roundMoney } from "../../Model/document/discount";
/// <reference path="../../vite-env.d.ts" />
import "../dashboard/components/dashboard.css";
import "../offer/offerReview.css";
import "./invoice.css";
import { useEffect, useRef, useState } from "react";
import { ChevronDown, FileText, Plus, Trash2, UserRound } from "lucide-react";
import { useNavigate, useParams } from "react-router-dom";
import ConfirmationDialog from "./ConfirmationDialog";
import DocumentSendChannelDialog from "./DocumentSendChannelDialog";
import {
  getCatalogItem,
  searchCatalogItems,
  type CatalogSearchItem,
} from "../../infrastructure/api/catalogApi";
import {
  getInvoice,
  InvoiceValidationError,
  type InvoiceDetails,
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
  updateInvoiceProjectName,
} from "../../infrastructure/api/documentApi";
import { getOffer } from "../../infrastructure/api/offerApi";
import { getCurrentUser } from "../../infrastructure/api/userApi";

const euro = new Intl.NumberFormat("de-DE", {
  style: "currency",
  currency: "EUR",
});


function localDateString(date = new Date()): string {
  return [date.getFullYear(), String(date.getMonth() + 1).padStart(2, "0"), String(date.getDate()).padStart(2, "0")].join("-");
}

function invoicePositionDiscount(position: InvoicePositionRecord): number {
  return roundMoney(Number(position.positionsPreis ?? 0) * (position.discountRate ?? 0) / 100);
}

type InvoiceCatalogField = {
  position: number;
  query: string;
};

export function InvoiceView() {
  const { invoiceId = "" } = useParams();
  const navigate = useNavigate();
  const [confirmation, setConfirmation] = useState<{
    title: string;
    description: string;
    confirmLabel: string;
    onConfirm: () => void;
  } | null>(null);
  const [invoice, setInvoice] = useState<InvoiceRecord | null>(null);
  const [title, setTitle] = useState("");
  const [error, setError] = useState("");
  const [pdfUrl, setPdfUrl] = useState("");
  const [previewError, setPreviewError] = useState("");
  const [pendingDiscounts, setPendingDiscounts] = useState<Record<number, string>>({});
  const [positionDiscountError, setPositionDiscountError] = useState("");
  const [catalogField, setCatalogField] = useState<InvoiceCatalogField | null>(null);
  const [catalogSearch, setCatalogSearch] = useState<{
    field: InvoiceCatalogField;
    results: CatalogSearchItem[];
    message: string;
  } | null>(null);
  const [catalogAdding, setCatalogAdding] = useState(false);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState("");
  const [actionError, setActionError] = useState("");
  const [dirty, setDirty] = useState(false);
  const [legacyIssuer, setLegacyIssuer] = useState({ name: "", address: "", email: "" });
  const [fieldErrors, setFieldErrors] = useState<Record<string, string>>({});
  const [sendAttempts, setSendAttempts] = useState<DocumentSendAttempt[]>([]);
  const [sendChannelOpen, setSendChannelOpen] = useState(false);
  const [showMissingInvoiceDetails, setShowMissingInvoiceDetails] = useState(false);
  const invoiceDetailsRef = useRef<HTMLDetailsElement>(null);
  const [sendHistoryError, setSendHistoryError] = useState("");
  const attemptIdRef = useRef<string | null>(null);
  const persistedProjectNameRef = useRef<string | null>(null);
  const pendingNewPositionFocusRef = useRef(false);
  const lastPositionDescriptionRef = useRef<HTMLInputElement>(null);
  const editable = Boolean(invoice && !invoice.rechnungsnummer);
  const latestSendAttempt = sendAttempts[0];
  const sendInProgress = latestSendAttempt?.result === "IN_PROGRESS";

  useEffect(() => {
    let active = true;
    setInvoice(null);
    setTitle("");
    persistedProjectNameRef.current = null;
    setError("");
    setSendAttempts([]);
    setSendHistoryError("");
    attemptIdRef.current = null;

    async function loadInvoice() {
      try {
        const record = await getInvoice(invoiceId);
        if (!active) return;

        if (!record.details && record.rechnungsnummer) {
          const profile = await getCurrentUser().catch(() => null);
          if (!active) return;
          setLegacyIssuer({
            name: profile?.companyName || [profile?.firstName, profile?.lastName].filter(Boolean).join(" "),
            address: [[profile?.street, profile?.houseNumber].filter(Boolean).join(" "),
              [profile?.zipCode, profile?.city].filter(Boolean).join(" "), profile?.country].filter(Boolean).join(", "),
            email: profile?.companyEmail || profile?.email || "",
          });
        }
        if (!record.details && !record.rechnungsnummer) {
          const profile = await getCurrentUser().catch(() => null);
          record.details = {
            invoiceDate: localDateString(), serviceDate: "",
            name: profile?.companyName || [profile?.firstName, profile?.lastName].filter(Boolean).join(" "),
            street: profile?.street || "", houseNumber: profile?.houseNumber || "",
            zipCode: profile?.zipCode || "", city: profile?.city || "", email: profile?.companyEmail || profile?.email || "",
            taxNumber: profile?.taxNumber || "", vatId: profile?.vatId || "",
          };
        }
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
        if (active) {
          const projectName = record.projectName ?? offer?.title ?? "";
          persistedProjectNameRef.current = record.projectName ?? null;
          setTitle(projectName);
          setInvoice((current) => current && ({ ...current, projectName }));
        }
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
        const pdf = await previewInvoiceDocument(invoice, issuerFor(invoice));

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
  }, [invoice, legacyIssuer]);

  useEffect(() => {
    if (!pendingNewPositionFocusRef.current) return;
    pendingNewPositionFocusRef.current = false;
    const frame = window.requestAnimationFrame(() => {
      lastPositionDescriptionRef.current?.scrollIntoView({ block: "center", behavior: "smooth" });
      lastPositionDescriptionRef.current?.focus();
    });
    return () => window.cancelAnimationFrame(frame);
  }, [invoice?.positions.length]);

  useEffect(() => {
    const field = catalogField;
    const query = field?.query.trim() ?? "";
    if (!field || !editable || query.length < 2) {
      setCatalogSearch(null);
      return;
    }

    let active = true;
    const timer = window.setTimeout(async () => {
      try {
        const results = await searchCatalogItems(query);
        if (active) {
          setCatalogSearch({
            field,
            results,
            message: results.length ? "" : "Keine passenden Katalogartikel gefunden.",
          });
        }
      } catch {
        if (active) {
          setCatalogSearch({
            field,
            results: [],
            message: "Die Katalogsuche ist fehlgeschlagen.",
          });
        }
      }
    }, 250);

    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [catalogField, editable]);

  const netAmount = Number(invoice?.gesamtPreis ?? 0);
  const deduction = invoice
    ? invoice.discount
      ? discountAmount(invoice.discount, invoice.positions)
      : roundMoney(invoice.positions.reduce(
          (sum, position) => sum + invoicePositionDiscount(position),
          0,
        ))
    : 0;
  const subtotal = roundMoney(netAmount + deduction);
  const taxAmount = roundMoney(netAmount * 0.19);
  const cashSummary = cashDiscountSummary(roundMoney(netAmount + taxAmount), invoice?.cashDiscount, invoice?.details?.invoiceDate);

  function changePositions(positions: InvoicePositionRecord[], discount: InvoiceRecord["discount"] = invoice?.discount) {
    setPendingDiscounts({});
    setDirty(true);
    setNotice("");
    setInvoice((current) => {
      if (!current) return current;

      const recalculated = positions.map((position) => ({
        ...position,
        positionsPreis: roundMoney(Number(position.menge) * Number(position.einzelPreis)),
      }));

      return {
        ...current,
        positions: recalculated,
        discount,
        gesamtPreis: roundMoney(recalculated.reduce(
          (sum, position) => sum + Number(position.positionsPreis),
          0,
        ) - (discount ? discountAmount(discount, recalculated)
          : recalculated.reduce((sum, position) => sum + invoicePositionDiscount(position), 0))),
      };
    });
  }

  function addPosition() {
    if (!invoice || !editable || busy) return;
    pendingNewPositionFocusRef.current = true;
    changePositions([
      ...invoice.positions,
      { bezeichnung: "", menge: 1, einheit: "", einzelPreis: 0, positionsPreis: 0 },
    ]);
  }

  async function selectCatalogItem(positionIndex: number, articleId: string) {
    if (!invoice || !editable || busy || catalogAdding) return;

    setCatalogAdding(true);
    try {
      const item = await getCatalogItem(articleId);
      let netPrice = "";

      if (item.currency === "EUR" && Number.isFinite(item.price)) {
        if (item.priceBasis === "NET") {
          netPrice = String(item.price);
        } else if (item.priceBasis === "GROSS") {
          netPrice = (item.price / (1 + (item.taxRate ?? 19) / 100)).toFixed(2);
        }
      }

      changePositions(invoice.positions.map((position, index) =>
        index === positionIndex
          ? {
              ...position,
              type: "MATERIAL",
              bezeichnung: item.name,
              einheit: item.unit,
              einzelPreis: netPrice,
            }
          : position,
      ));
      setCatalogField(null);
      setCatalogSearch(null);
      setNotice(netPrice ? "" : "Bitte trage den Nettoeinzelpreis in Euro ein.");
    } catch {
      const field = catalogField ?? { position: positionIndex, query: "" };
      setCatalogSearch({
        field,
        results: [],
        message: "Der ausgewählte Katalogartikel konnte nicht geladen werden.",
      });
    } finally {
      setCatalogAdding(false);
    }
  }

  async function persistProjectName() {
    if (!invoice || !editable) return;
    const projectName = title.trim();
    if (projectName === (persistedProjectNameRef.current ?? "")) return;

    try {
      const updated = await updateInvoiceProjectName(invoice.id, projectName);
      persistedProjectNameRef.current = updated.projectName ?? null;
      setInvoice((current) => current && ({
        ...current,
        projectName: updated.projectName,
      }));
      setTitle(updated.projectName ?? "");
      setActionError("");
      setNotice("Projekt/Betreff gespeichert.");
    } catch (failure: unknown) {
      setActionError(
        failure instanceof Error ? failure.message : "Projekt/Betreff konnte nicht gespeichert werden.",
      );
    }
  }

  function showInvoiceValidation(failure: InvoiceValidationError, sending: boolean) {
    setFieldErrors(failure.fieldErrors);
    if (failure.invoice) {
      setInvoice(failure.invoice);
      setTitle(failure.invoice.projectName ?? "");
      persistedProjectNameRef.current = failure.invoice.projectName ?? null;
      setDirty(false);
    }
    if (sending && Object.keys(failure.fieldErrors).length > 0) {
      setSendChannelOpen(false);
      setShowMissingInvoiceDetails(true);
    }
  }

  async function submitInvoice(send: boolean) {
    if (!invoice || busy) return;
    if (
      send && latestSendAttempt?.result === "UNKNOWN" &&
      !window.confirm(
        "Der vorherige Versandstatus ist unklar. Die E-Mail könnte bereits zugestellt worden sein. Trotzdem erneut senden?",
      )
    ) return;

    setBusy(true);
    setActionError("");
    setFieldErrors({});
    setNotice("");

    try {
      const invoiceWithProjectName = {
        ...invoice,
        projectName: title.trim() || null,
      };
      if (!send) {
        const saved = await saveInvoicePositions(invoice.id, invoiceWithProjectName);
        setInvoice(saved);
        setTitle(saved.projectName ?? "");
        persistedProjectNameRef.current = saved.projectName ?? null;
        setDirty(false);
        setNotice("Rechnung gespeichert.");
        return;
      }

      let prepared: InvoiceRecord = invoiceWithProjectName;
      if (!prepared.rechnungsnummer) {
        prepared = await prepareInvoiceSending(invoice.id, invoiceWithProjectName);
        setInvoice(prepared);
        setTitle(prepared.projectName ?? "");
        persistedProjectNameRef.current = prepared.projectName ?? null;
        setDirty(false);
      }

      const isResend = Boolean(prepared.sentAt) || sendAttempts.length > 0;
      if (!isResend) {
        await generateInvoiceDocument(prepared.offerBusinessKey, prepared, issuerFor(prepared));
      }

      const attemptId = attemptIdRef.current ?? crypto.randomUUID();
      attemptIdRef.current = attemptId;
      const attempt = await shareInvoice(prepared.offerBusinessKey, {
        attemptId,
          resend: isResend,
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
      if (attempt.result === "UNKNOWN") {
        setActionError("Der Versandstatus ist unklar. Prüfe, ob die E-Mail angekommen ist.");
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
      if (failure instanceof InvoiceValidationError) {
        showInvoiceValidation(failure, send);
      }
      setActionError(
        failure instanceof Error ? failure.message : "Die Aktion ist fehlgeschlagen.",
      );
    } finally {
      setBusy(false);
    }
  }

  async function prepareInvoiceSharePdf(): Promise<File | null> {
    if (!invoice || busy || sendInProgress) return null;
    let prepared = invoice;
    if (!prepared.rechnungsnummer) {
      try {
        prepared = await prepareInvoiceSending(invoice.id, {
          ...invoice,
          projectName: title.trim() || null,
        });
      } catch (failure) {
        if (failure instanceof InvoiceValidationError && Object.keys(failure.fieldErrors).length > 0) {
          showInvoiceValidation(failure, true);
          return null;
        }
        throw failure;
      }
      setInvoice(prepared);
      setTitle(prepared.projectName ?? "");
      persistedProjectNameRef.current = prepared.projectName ?? null;
      setDirty(false);
    }
    const pdf = await previewInvoiceDocument(prepared, issuerFor(prepared));
    const number = prepared.rechnungsnummer?.replace(/[^A-Za-z0-9_-]/g, "_") || "Entwurf";
    return new File([pdf], `Rechnung-${number}.pdf`, { type: "application/pdf" });
  }

  function requestInvoiceSend() {
    if (!invoice || busy || sendInProgress) return;
    if (latestSendAttempt?.result === "UNKNOWN") {
      void submitInvoice(true);
      return;
    }
    const resend = Boolean(invoice.sentAt) || sendAttempts.length > 0;
    setConfirmation({
      title: resend ? "Rechnung erneut versenden?" : "Rechnung versenden?",
      description: resend ? "Der E-Mail-Versand der Rechnung wird erneut angestoßen." : editable ? "Die Rechnung wird für den Versand vorbereitet und per E-Mail an den Kunden versendet. Nach Vergabe der Rechnungsnummer ist eine Bearbeitung nicht mehr möglich." : "Die Rechnung wird per E-Mail an den Kunden versendet.",
      confirmLabel: resend ? "Erneut versenden" : "Versenden",
      onConfirm: () => void submitInvoice(true),
    });
  }

  function requestRemovePosition(index: number) {
    if (!invoice || !editable || busy) return;
    const position = invoice.positions[index];
    if (!position) return;
    const remove = () => changePositions(invoice.positions.filter((_, i) => i !== index));
    if (!String(position.bezeichnung ?? "").trim() && !String(position.einheit ?? "").trim() && Number(position.menge) === 1 && Number(position.einzelPreis) === 0) {
      remove();
      return;
    }
    setConfirmation({
      title: "Position entfernen?",
      description: "Die Position wird aus dem Rechnungsentwurf entfernt.",
      confirmLabel: "Entfernen",
      onConfirm: remove,
    });
  }

  function issuerFor(record: InvoiceRecord) {
    const d = record.details;
    if (!d) return legacyIssuer;
    return {
      name: d?.name || "",
      address: [[d?.street, d?.houseNumber].filter(Boolean).join(" "),
        [d?.zipCode, d?.city].filter(Boolean).join(" ")].filter(Boolean).join(", "),
      email: d?.email || "",
    };
  }

  function fieldError(key: string) {
    return fieldErrors[key] ? <small id={`error-${key}`} className="wm-dashboard-error" role="alert">{fieldErrors[key]}</small> : null;
  }

  function inputError(key: string) {
    return { "aria-invalid": Boolean(fieldErrors[key]), "aria-describedby": fieldErrors[key] ? `error-${key}` : undefined };
  }

  function detailInput(key: keyof InvoiceDetails, label: string, type = "text") {
    return <label key={key}>{label}
      <input type={type} value={invoice?.details?.[key] || ""} disabled={!editable || busy}
        maxLength={255} {...inputError(`details.${key}`)}
        onChange={(event) => {
          setDirty(true); setNotice("");
          setInvoice((current) => current && ({ ...current,
            details: { ...current.details, [key]: event.target.value } as InvoiceDetails }));
        }} />
      {fieldError(`details.${key}`)}
    </label>;
  }

  function customerInput(key: keyof NonNullable<InvoiceRecord["kundendaten"]>, label: string) {
    return <label key={key}>{label}
      <input value={invoice?.kundendaten?.[key] || ""} disabled={!editable || busy}
        maxLength={255} {...inputError(`kundendaten.${key}`)}
        onChange={(event) => {
          setDirty(true); setNotice("");
          setInvoice((current) => current && ({ ...current,
            kundendaten: { ...current.kundendaten, [key]: event.target.value } }));
        }} />
      {fieldError(`kundendaten.${key}`)}
    </label>;
  }

  const customerName = [
    invoice?.kundendaten?.vorname,
    invoice?.kundendaten?.nachname,
  ].filter(Boolean).join(" ");

  return (
    <div className="dashboard-page wm-dashboard wm-offer-edit-page">
      {sendChannelOpen && (
        <DocumentSendChannelDialog
          documentLabel="Rechnung"
          preparePdf={prepareInvoiceSharePdf}
          senderName={invoice ? issuerFor(invoice).name : undefined}
          onEmail={() => {
            setSendChannelOpen(false);
            requestInvoiceSend();
          }}
          onClose={() => setSendChannelOpen(false)}
        />
      )}
      {showMissingInvoiceDetails && (
        <ConfirmationDialog
          title="Rechnungsangaben prüfen"
          description="Einige Pflichtangaben fehlen oder sind ungültig. Bitte korrigieren Sie die markierten Felder, bevor Sie die Rechnung versenden oder teilen."
          confirmLabel="Angaben prüfen"
          onConfirm={() => {
            setShowMissingInvoiceDetails(false);
            if (invoiceDetailsRef.current) invoiceDetailsRef.current.open = true;
          }}
        />
      )}
      {confirmation && (
        <ConfirmationDialog
          title={confirmation.title}
          description={confirmation.description}
          confirmLabel={confirmation.confirmLabel}
          onCancel={() => setConfirmation(null)}
          onConfirm={() => {
            setConfirmation(null);
            confirmation.onConfirm();
          }}
        />
      )}
      <header className="wm-dashboard-heading">
        <div>
          <h1>Rechnung <span>bearbeiten</span></h1>
        </div>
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
          <section className="wm-offer-meta-card wm-invoice-meta-card">
            <span className="wm-customer-summary-icon">
              <UserRound size={20} aria-hidden="true" />
            </span>
            <span>
              <small>Kunde</small>
              <strong>{customerName || invoice.kundendaten?.email || "–"}</strong>
            </span>
            <span>
              <small>Projekt/Betreff</small>
              <input
                aria-label="Projekt/Betreff"
                maxLength={255}
                value={title}
                disabled={!editable || busy}
                onChange={(event) => {
                  setTitle(event.target.value);
                  setNotice("");
                }}
                onBlur={() => void persistProjectName()}
              />
            </span>
            <span>
              <small>Rechnungsnummer</small>
              <strong>{invoice.rechnungsnummer || "–"}</strong>
            </span>
            <span>
              <small>Kundennummer</small>
              <strong>{invoice.kundendaten?.kundennummer?.replace(/^KD-(\d+)-(\d+)$/, "$1$2") || "–"}</strong>
            </span>
            <span>
              <small>Rechnungsdatum</small>
              <strong>{new Date(invoice.details?.invoiceDate || invoice.createdAt).toLocaleDateString("de-DE")}</strong>
            </span>
          </section>

          {(editable || invoice.details) && <details ref={invoiceDetailsRef} className="wm-invoice-details-toggle">
            <summary>
              <span>Rechnungsangaben</span>
              <ChevronDown size={16} aria-hidden="true" />
            </summary>
            <div className="wm-invoice-details">
            <fieldset><legend>Rechnungssteller</legend>
              {detailInput("name", "Name / Firma")}
              {detailInput("street", "Straße")}{detailInput("houseNumber", "Hausnummer")}
              {detailInput("zipCode", "PLZ")}{detailInput("city", "Ort")}
              {detailInput("taxNumber", "Steuernummer")}{detailInput("vatId", "USt-IdNr.")}
            </fieldset>
            <fieldset><legend>Rechnungsempfänger</legend>
              {customerInput("vorname", "Vorname")}{customerInput("nachname", "Nachname / Firma")}
              {customerInput("strasse", "Straße")}{customerInput("hausnummer", "Hausnummer")}
              {customerInput("plz", "PLZ")}{customerInput("ort", "Ort")}
              {customerInput("email", "E-Mail für den Versand")}
            </fieldset>
            <fieldset><legend>Rechnungsdaten</legend>
              {detailInput("invoiceDate", "Rechnungsdatum", "date")}
              {detailInput("serviceDate", "Leistungsdatum", "date")}
              <p>EUR · Umsatzsteuer 19 %</p>
            </fieldset>
            </div>
          </details>
          }
          <section className="wm-offer-edit-grid wm-invoice-edit-grid">
            <div className="wm-offer-lines-panel">
              <div className="wm-section-heading">
                <h2><FileText size={17} aria-hidden="true" /> Positionen</h2>
              </div>

              <div className="wm-offer-table-wrap">
                <table className="wm-offer-edit-table">
                  <thead>
                    <tr>
                      <th scope="col">Pos.</th>
                      <th>Bezeichnung</th>
                      <th>Menge</th>
                      <th>Einheit</th>
                      <th>Einzelpreis (€)</th>
                      <th>Gesamt</th>
                      <th><span className="wm-sr-only">Aktionen</span></th>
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
                          <td data-label="Pos."><span className="wm-offer-position-index">{index + 1}</span></td>
                          <td className="wm-offer-description-cell" data-label="Bezeichnung">
                            <div
                              onBlur={(event) => {
                                if (!event.currentTarget.contains(event.relatedTarget)) {
                                  setCatalogField((current) =>
                                    current?.position === index ? null : current,
                                  );
                                }
                              }}
                              onKeyDown={(event) => {
                                if (event.key === "Escape") {
                                  event.currentTarget.querySelector("input")?.focus();
                                  setCatalogField(null);
                                }
                              }}
                            >
                              <input aria-label={`Bezeichnung, Position ${index + 1}`}
                                ref={index === invoice.positions.length - 1 ? lastPositionDescriptionRef : undefined}
                                autoComplete="off"
                                {...inputError(`positions[${index}].bezeichnung`)} value={position.bezeichnung ?? ""}
                                disabled={!editable || busy} readOnly={catalogAdding}
                                onFocus={() => setCatalogField((current) =>
                                  current?.position === index
                                    ? current
                                    : { position: index, query: position.bezeichnung ?? "" },
                                )}
                                onChange={(event) => {
                                  const query = event.target.value;
                                  update({ bezeichnung: query });
                                  setCatalogField({ position: index, query });
                                }} />
                              {editable &&
                                catalogField?.position === index &&
                                catalogField.query.trim().length >= 2 && (
                                  catalogSearch?.field.position === catalogField.position
                                    && catalogSearch.field.query === catalogField.query ? (
                                      <>
                                        {catalogSearch.results.length > 0 && (
                                          <ul className="wm-offer-catalog-results" aria-label="Katalogvorschläge">
                                            {catalogSearch.results.map((item) => (
                                              <li key={item.id}>
                                                <button
                                                  type="button"
                                                  aria-disabled={catalogAdding}
                                                  onClick={() => void selectCatalogItem(index, item.id)}
                                                >
                                                  {item.name}
                                                  <small>{item.articleNumber}</small>
                                                </button>
                                              </li>
                                            ))}
                                          </ul>
                                        )}
                                        {(catalogAdding || catalogSearch.message) && (
                                          <small role="status">
                                            {catalogAdding ? "Artikel wird geladen …" : catalogSearch.message}
                                          </small>
                                        )}
                                      </>
                                    ) : <small role="status">Katalog wird durchsucht …</small>
                                )}
                            </div>
                            {fieldError(`positions[${index}].bezeichnung`)}
                          </td>
                          <td data-label="Menge">
                            <input aria-label={`Menge, Position ${index + 1}`}
                              type="number" min="0.0001" step="0.0001"
                              {...inputError(`positions[${index}].menge`)} value={position.menge ?? ""} disabled={!editable || busy}
                              onChange={(event) => update({ menge: event.target.value })} />
                            {fieldError(`positions[${index}].menge`)}
                          </td>
                          <td data-label="Einheit">
                            <input aria-label={`Einheit, Position ${index + 1}`}
                              {...inputError(`positions[${index}].einheit`)} value={position.einheit ?? ""} disabled={!editable || busy}
                              onChange={(event) => update({ einheit: event.target.value })} />
                            {fieldError(`positions[${index}].einheit`)}
                          </td>
                          <td data-label="Einzelpreis (€)">
                            <input aria-label={`Einzelpreis, Position ${index + 1}`}
                              type="number" min="0" step="0.01"
                              {...inputError(`positions[${index}].einzelPreis`)} value={position.einzelPreis ?? ""} disabled={!editable || busy}
                              onChange={(event) => update({ einzelPreis: event.target.value })} />
                            {fieldError(`positions[${index}].einzelPreis`)}
                          </td>
                          <td className="wm-offer-line-total" data-label="Gesamt">
                            <span className="wm-offer-total-box">
                              <span>{euro.format(Number(position.positionsPreis) - invoicePositionDiscount(position))}</span>
                              {position.discountRate != null && (
                                <small>
                                  −{euro.format(invoicePositionDiscount(position))} ({position.discountRate} %)
                                </small>
                              )}
                            </span>
                          </td>
                          <td data-label="Aktionen">
                            <button type="button" className="wm-icon-button wm-delete-position"
                              aria-label={`Position ${index + 1} entfernen`} disabled={!editable || busy}
                              onClick={() => requestRemovePosition(index)}>
                              <Trash2 size={15} aria-hidden="true" />
                            </button>
                          </td>
                        </tr>
                      );
                    })}
                    {invoice.positions.length === 0 && (
                      <tr>
                        <td className="wm-empty-cell" colSpan={7}>
                          Keine Positionen vorhanden.
                        </td>
                      </tr>
                    )}
                  </tbody>
                </table>
              </div>
              {fieldError("positions")}
              <button
                type="button"
                className="wm-add-position-link"
                disabled={!editable || busy}
                onClick={addPosition}
                title={!editable ? "Nur Rechnungsentwürfe können bearbeitet werden." : undefined}
              >
                <Plus size={14} aria-hidden="true" />
                Position hinzufügen
              </button>
            </div>

            <aside className="wm-offer-preview-panel">
              <h2><FileText size={17} aria-hidden="true" /> Rechnungsvorschau</h2>

              <div className={`wm-offer-preview${pdfUrl ? " wm-offer-preview-pdf" : ""}`}>
                {pdfUrl ? (
                  <iframe title="Rechnungsvorschau" src={`${pdfUrl}#toolbar=0&navpanes=0&scrollbar=0&view=Fit`} />
                ) : (
                  <p role={previewError ? "alert" : "status"}>
                    {previewError || (invoice.positions.length
                      ? "PDF-Vorschau wird geladen …"
                      : "Für die Vorschau ist mindestens eine Position erforderlich.")}
                  </p>
                )}
              </div>

              {editable && invoice.positions.length > 0 && (
                <details className="wm-offer-position-discounts">
                  <summary>Rabatt hinzufügen</summary>
                  {invoice.discount && <p>Beim Anwenden wird der bisherige Kategorienrabatt ersetzt.</p>}
                  <div className="wm-offer-position-discounts-scroll">
                    <table>
                      <thead><tr><th scope="col">Pos.</th><th scope="col">Bezeichnung</th><th scope="col">Rabatt (%)</th></tr></thead>
                      <tbody>
                        {invoice.positions.map((position, index) => (
                          <tr key={position.id ?? index}>
                            <td>{index + 1}</td>
                            <td>{position.bezeichnung || "Unbenannte Position"}</td>
                            <td>
                              <input aria-label={`Rabatt für Position ${index + 1}`} inputMode="decimal" disabled={busy}
                                value={pendingDiscounts[index] ?? String(position.discountRate ?? "").replace(".", ",")}
                                onChange={(event) => {
                                  const value = event.target.value;
                                  setPendingDiscounts((current) => ({ ...current, [index]: value }));
                                }} />
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                  {positionDiscountError && <p role="alert">{positionDiscountError}</p>}
                  <div style={{ display: "flex", flexWrap: "wrap", gap: "0.5rem", marginTop: "0.75rem" }}>
                    <button className="wm-button wm-button-primary" type="button"
                      disabled={busy || !Object.keys(pendingDiscounts).length}
                      onClick={() => {
                        const values = Object.values(pendingDiscounts).map((value) => value.trim());
                        if (values.some((value) => value && (!/^\d{1,3}(?:[.,]\d{1,2})?$/.test(value)
                            || Number(value.replace(",", ".")) > 100))) {
                          setPositionDiscountError("Gib einen Rabatt von 0 bis 100 % mit höchstens zwei Nachkommastellen ein.");
                          return;
                        }
                        changePositions(invoice.positions.map((position, index) =>
                          pendingDiscounts[index] === undefined ? position : {
                            ...position,
                            discountRate: Number(pendingDiscounts[index].trim().replace(",", ".")) || null,
                          },
                        ), null);
                        setPositionDiscountError("");
                      }}>Rabatt anwenden</button>
                    <button className="wm-button wm-button-secondary" type="button" disabled={busy}
                      onClick={() => {
                        changePositions(invoice.positions.map((position) => ({ ...position, discountRate: null })), null);
                        setPositionDiscountError("");
                      }}>Alle Rabatte entfernen</button>
                  </div>
                </details>
              )}
              <CashDiscountFields value={invoice.cashDiscount} disabled={!editable || busy} onChange={cashDiscount => {
                setInvoice({...invoice, cashDiscount}); setDirty(true); setNotice("");
              }} />
              {fieldError("cashDiscount.days")}
              {fieldError("gesamtPreis")}
              <div className="wm-offer-summary">
                <h3>Zusammenfassung</h3>
                <p><span>Zwischensumme</span><strong>{euro.format(subtotal)}</strong></p>
                {deduction > 0 && (
                  <p>
                    <span>{invoice.discount ? discountLabel(invoice.discount) : "Positionsrabatt"}</span>
                    <strong>−{euro.format(deduction)}</strong>
                  </p>
                )}
                <p><span>MwSt. (19 %)</span><strong>{euro.format(taxAmount)}</strong></p>
                <p className="wm-offer-grand-total">
                  <span>Gesamtbetrag</span>
                  <strong>{euro.format(netAmount + taxAmount)}</strong>
                </p>
              </div>

              {invoice.cashDiscount && <p className="wm-dashboard-feedback" role="note">
                {cashSummary
                  ? `Bei Zahlung bis ${cashSummary.deadline} (${invoice.cashDiscount.days} Tage ab Rechnungsdatum) ${invoice.cashDiscount.rate} % Skonto: Zahlbetrag ${euro.format(cashSummary.payable)}.`
                  : "Bitte prüfe Rechnungsdatum, Skontosatz und Skontofrist."}
              </p>}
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
              onClick={() => setSendChannelOpen(true)}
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
          {latestSendAttempt?.result === "UNKNOWN" && (
            <p role="status">
              Der letzte Versandstatus ist unklar. Prüfe den Posteingang vor einem erneuten Versand.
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