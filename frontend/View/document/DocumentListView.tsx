/// <reference path="../../vite-env.d.ts" />
import "../dashboard/components/dashboard.css";
import ConfirmationDialog from "./ConfirmationDialog";
import { useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { Check, Copy, Search, Trash2, X } from "lucide-react";
import { ProfileSelect } from "../dashboard/components/ProfileSelect";
import {
  getDocumentOffers,
  getInvoices,
  type InvoiceRecord,
} from "../../infrastructure/api/documentApi";
import { getCustomers, type CustomerProfile } from "../../infrastructure/api/userApi";
import {
  deleteOffer,
  duplicateOffer,
  getOffer,
  updateOfferDecision,
  type OfferRecord,
} from "../../infrastructure/api/offerApi";

type DocumentTab = "angebote" | "rechnungen";

const euro = new Intl.NumberFormat("de-DE", {
  style: "currency",
  currency: "EUR",
});

function formatDate(value?: string) {
  if (!value) return "Datum nicht verfügbar";
  const date = new Date(value);
  return Number.isNaN(date.valueOf())
    ? "Datum nicht verfügbar"
    : date.toLocaleDateString("de-DE");
}

function formatGrossPrice(value?: number | string | null) {
  if (value == null || String(value).trim() === "") return "–";

  const net = Number(value);
  if (!Number.isFinite(net)) return "–";

  const tax = Number((net * 0.19).toFixed(2));
  return euro.format(net + tax);
}

function customerLabel(customer?: CustomerProfile) {
  return customer?.companyName?.trim()
    || [customer?.firstName, customer?.lastName].filter(Boolean).join(" ")
    || customer?.email
    || "";
}

function invoiceCustomerLabel(invoice: InvoiceRecord) {
  return [invoice.kundendaten?.vorname, invoice.kundendaten?.nachname]
    .filter(Boolean)
    .join(" ")
    || invoice.kundendaten?.email
    || "Kundenname nicht verfügbar";
}

function getRejectionComment(offer: OfferRecord): string | undefined {
  if (offer.status !== "ABGELEHNT") return undefined;

  const prefix = "Kundenkommentar: ";
  const latestDecision = (offer.statusHistory ?? [])
    .filter((entry) => ["ANGENOMMEN", "ABGELEHNT", "AENDERUNG_GEWUENSCHT"].includes(entry.status))
    .sort((a, b) =>
      (b.zeitpunkt ?? "").localeCompare(a.zeitpunkt ?? "")
      || (b.id ?? 0) - (a.id ?? 0),
    )[0];

  if (
    latestDecision?.status === "ABGELEHNT"
    && latestDecision.notiz?.startsWith(prefix)
  ) {
    return latestDecision.notiz.slice(prefix.length);
  }

  return undefined;
}

function statusLabel(status: string) {
  const labels: Record<string, string> = {
    VERSENDET: "Versendet",
    ERSETZT: "Ersetzt",
    ANGENOMMEN: "Angenommen",
    ABGELEHNT: "Abgelehnt",
    AENDERUNG_GEWUENSCHT: "Änderung gewünscht",
    ENTWURF: "Entwurf",
    IN_BEARBEITUNG: "In Bearbeitung",
    NUMMERIERT: "Nummeriert",
  };

  return labels[status] ?? status.replace(/_/g, " ");
}

function invoiceStatus(invoice: InvoiceRecord) {
  if (invoice.sentAt) return "VERSENDET";
  return invoice.rechnungsnummer ? "NUMMERIERT" : "ENTWURF";
}

export function DocumentListView() {
  const [searchParams, setSearchParams] = useSearchParams();
  const navigate = useNavigate();
  const tab: DocumentTab =
    searchParams.get("tab") === "rechnungen" ? "rechnungen" : "angebote";

  const [offers, setOffers] = useState<OfferRecord[]>([]);
  const [offerToDelete, setOfferToDelete] = useState<OfferRecord | null>(null);
  const [deletingOffer, setDeletingOffer] = useState(false);
  const [deleteError, setDeleteError] = useState("");
  const [invoices, setInvoices] = useState<InvoiceRecord[]>([]);
  const [customers, setCustomers] = useState<CustomerProfile[]>([]);
  const [customersError, setCustomersError] = useState(false);
  const [offersError, setOffersError] = useState<string | null>(null);
  const [invoicesError, setInvoicesError] = useState<string | null>(null);
  const [offersLoading, setOffersLoading] = useState(true);
  const [invoicesLoading, setInvoicesLoading] = useState(true);
  const [search, setSearch] = useState("");
  const [pendingDecision, setPendingDecision] = useState<string | null>(null);
  const [decisionError, setDecisionError] = useState("");
  const [duplicatingOffer, setDuplicatingOffer] = useState<string | null>(null);
  const [duplicateError, setDuplicateError] = useState("");
  const [statusFilter, setStatusFilter] = useState("alle");

  useEffect(() => {
    let active = true;

    void getCustomers()
      .then((result) => {
        if (active) setCustomers(result);
      })
      .catch(() => {
        if (active) setCustomersError(true);
      });

    void getDocumentOffers()
      .then((result) => {
        if (active) setOffers(result);
      })
      .catch((failure: unknown) => {
        if (active) {
          setOffersError(
            failure instanceof Error
              ? `Angebote konnten nicht geladen werden: ${failure.message}`
              : "Angebote konnten nicht geladen werden.",
          );
        }
      })
      .finally(() => {
        if (active) setOffersLoading(false);
      });

    void getInvoices()
      .then((result) => {
        if (active) setInvoices(result);
      })
      .catch((failure: unknown) => {
        if (active) {
          setInvoicesError(
            failure instanceof Error
              ? `Rechnungen konnten nicht geladen werden: ${failure.message}`
              : "Rechnungen konnten nicht geladen werden.",
          );
        }
      })
      .finally(() => {
        if (active) setInvoicesLoading(false);
      });

    return () => {
      active = false;
    };
  }, []);

  const customersById = useMemo(
    () => new Map(customers.map((customer) => [String(customer.id), customer])),
    [customers],
  );

  const offersByKey = useMemo(
    () => new Map(offers.map((offer) => [offer.businessKey, offer])),
    [offers],
  );

  const filteredOffers = useMemo(() => {
    const query = search.trim().toLocaleLowerCase("de");

    return offers.filter((offer) => {
      const matchesQuery = !query || [
        offer.title,
        offer.offerNumber,
        offer.businessKey,
        offer.status,
        statusLabel(offer.status),
        customerLabel(customersById.get(String(offer.customerId))),
      ].filter(Boolean).join(" ").toLocaleLowerCase("de").includes(query);

      const matchesStatus = statusFilter === "alle" || offer.status === statusFilter;
      return matchesQuery && matchesStatus;
    });
  }, [offers, customersById, search, statusFilter]);

  const filteredInvoices = useMemo(() => {
    const query = search.trim().toLocaleLowerCase("de");

    return invoices.filter((invoice) => {
      const matchesQuery = !query || [
        invoice.rechnungsnummer,
        invoice.offerBusinessKey,
        offersByKey.get(invoice.offerBusinessKey)?.title,
        invoice.kundendaten?.vorname,
        invoice.kundendaten?.nachname,
        invoice.kundendaten?.email,
      ].filter(Boolean).join(" ").toLocaleLowerCase("de").includes(query);
      const matchesStatus = statusFilter === "alle" || invoiceStatus(invoice) === statusFilter;
      return matchesQuery && matchesStatus;
    });
  }, [invoices, offersByKey, search, statusFilter]);

  const decisionDialogRef = useRef<HTMLDialogElement>(null);
  const [decisionToConfirm, setDecisionToConfirm] = useState<{
    offer: OfferRecord;
    status: "ANGENOMMEN" | "ABGELEHNT";
  } | null>(null);

  function openDecisionDialog(
    offer: OfferRecord,
    status: "ANGENOMMEN" | "ABGELEHNT",
  ) {
    setDecisionToConfirm({ offer, status });
    decisionDialogRef.current?.showModal();
  }

  async function recordDecision(
    offer: OfferRecord,
    status: "ANGENOMMEN" | "ABGELEHNT",
  ) {
    if (pendingDecision) return;

    setPendingDecision(offer.businessKey);
    setDecisionError("");

    try {
      await updateOfferDecision(offer.businessKey, status);

      setOffers((current) =>
        current.map((item) =>
          item.businessKey === offer.businessKey ? { ...item, status } : item,
        ),
      );

      try {
        const updated = await getOffer(offer.businessKey);
        setOffers((current) =>
          current.map((item) =>
            item.businessKey === updated.businessKey ? updated : item,
          ),
        );
      } catch {
        setDecisionError("Die Entscheidung wurde gespeichert. Lade die Seite neu, um die Angebotsdaten zu aktualisieren.");
      }
    } catch (failure: unknown) {
      setDecisionError(
        failure instanceof Error ? failure.message : "Die Entscheidung konnte nicht gespeichert werden.",
      );
    } finally {
      setPendingDecision(null);
    }
  }

  async function removeOfferDraft(offer: OfferRecord) {
    if (offer.status !== "ENTWURF" || deletingOffer) return;

    setOfferToDelete(null);
    setDeletingOffer(true);
    setDeleteError("");

    try {
      await deleteOffer(offer.businessKey);
      setOffers((current) => current.filter((item) => item.businessKey !== offer.businessKey));
    } catch (error) {
      setDeleteError(error instanceof Error ? error.message : "Angebot konnte nicht gelöscht werden.");
    } finally {
      setDeletingOffer(false);
    }
  }

  async function createOfferDuplicate(offer: OfferRecord) {
    if (duplicatingOffer) return;

    setDuplicatingOffer(offer.businessKey);
    setDuplicateError("");
    try {
      const duplicate = await duplicateOffer(offer.businessKey);
      navigate(`/angebote/${encodeURIComponent(duplicate.businessKey)}/bearbeiten`);
    } catch (failure: unknown) {
      setDuplicateError(
        failure instanceof Error
          ? failure.message
          : "Angebot konnte nicht dupliziert werden.",
      );
    } finally {
      setDuplicatingOffer(null);
    }
  }

  function setTab(nextTab: DocumentTab) {
    setSearchParams({ tab: nextTab });
    setStatusFilter("alle");
  }

  const loading = tab === "angebote" ? offersLoading : invoicesLoading;
  const error = tab === "angebote" ? offersError : invoicesError;
  const isEmpty = tab === "angebote"
    ? filteredOffers.length === 0
    : filteredInvoices.length === 0;

  return (
    <div className="dashboard-page wm-dashboard wm-document-page">
      <header className="wm-dashboard-heading">
        <div>
          <h1>Deine <span>Dokumente</span></h1>
          <p className="wm-dashboard-description">Angebote und Rechnungen an einem Ort.</p>
        </div>
      </header>

      <section className="wm-list-panel wm-document-panel">
        <div className="wm-document-tabs" role="tablist" aria-label="Dokumenttyp">
          <button
            type="button"
            role="tab"
            aria-selected={tab === "angebote"}
            className={tab === "angebote" ? "is-active" : ""}
            onClick={() => setTab("angebote")}
          >
            Angebote
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={tab === "rechnungen"}
            className={tab === "rechnungen" ? "is-active" : ""}
            onClick={() => setTab("rechnungen")}
          >
            Rechnungen
          </button>
        </div>

        <div className="wm-document-toolbar">
          <label className="wm-search-field">
            <Search size={16} aria-hidden="true" />
            <input
              aria-label="Dokumente suchen"
              value={search}
              onChange={(event) => setSearch(event.target.value)}
              placeholder="Nach Kunde, Titel oder Dokumentnummer suchen"
            />
          </label>

          <div className="wm-filter-select">
            <ProfileSelect
              value={statusFilter}
              onChange={setStatusFilter}
              options={tab === "angebote"
                ? [
                    ["alle", "Alle Angebote"],
                    ["ENTWURF", "Entwürfe"],
                    ["VERSENDET", "Versendet"],
                    ["ERSETZT", "Ersetzt"],
                    ["ANGENOMMEN", "Angenommen"],
                    ["ABGELEHNT", "Abgelehnt"],
                    ["AENDERUNG_GEWUENSCHT", "Änderung gewünscht"],
                  ]
                : [
                    ["alle", "Alle Rechnungen"],
                    ["ENTWURF", "Entwürfe"],
                    ["NUMMERIERT", "Nummeriert"],
                    ["VERSENDET", "Versendet"],
                  ]}
              label={tab === "angebote" ? "Angebote filtern" : "Rechnungen filtern"}
              triggerLabel="Filter"
              typeahead
            />
          </div>
        </div>

        {tab === "angebote" && customersError && (
          <p className="wm-dashboard-feedback" role="status">
            Kundennamen konnten nicht geladen werden.
          </p>
        )}

        {error && (
          <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">{error}</p>
        )}

        {tab === "angebote" && decisionError && (
          <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">
            {decisionError}
          </p>
        )}
        {tab === "angebote" && duplicateError && (
          <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">
            {duplicateError}
          </p>
        )}

        {loading ? (
          <p className="wm-dashboard-feedback">
            {tab === "angebote" ? "Angebote" : "Rechnungen"} werden geladen …
          </p>
        ) : error ? null : isEmpty ? (
          <div className="wm-empty-state">
            {search || statusFilter !== "alle"
              ? "Keine passenden Dokumente gefunden."
              : tab === "angebote"
                ? "Noch keine Angebote vorhanden."
                : "Noch keine Rechnungen vorhanden."}
          </div>
        ) : tab === "angebote" ? (
          <div className="wm-doc-table">
            <div className="wm-doc-head wm-doc-grid-offer" aria-hidden="true">
              <span>Angebot</span>
              <span>Kundennr.</span>
              <span>Angebotsnr.</span>
              <span>Erstellt</span>
              <span>Status</span>
              <span className="wm-doc-right">Betrag</span>
              <span className="wm-doc-right">Aktionen</span>
            </div>
            <ul className="wm-doc-list">
              {filteredOffers.map((offer) => {
                const customer = customersById.get(String(offer.customerId));
                const personName = [customer?.firstName?.trim(), customer?.lastName?.trim()]
                  .filter(Boolean)
                  .join(" ");
                const subtitle = [personName, customer?.companyName?.trim()]
                  .filter(Boolean)
                  .join(" · ")
                  || (offer.customerId ? "Kunde nicht verfügbar" : "Kein Kunde zugeordnet");
                const rejectionComment = getRejectionComment(offer);

                return (
                  <li
                    key={offer.businessKey}
                    className={`wm-doc-row wm-doc-grid-offer${offer.status === "ABGELEHNT" ? " is-rejected" : ""}`}
                  >
                    <div className="wm-doc-main">
                      <Link
                        className="wm-doc-title"
                        to={`/angebote/${encodeURIComponent(offer.businessKey)}/bearbeiten`}
                      >
                        {offer.title || "Angebot"}
                      </Link>
                      <span className="wm-doc-sub">
                        {subtitle}
                        {offer.replacedByOfferBusinessKey && (
                          <>
                            {" · "}
                            <Link
                              className="wm-doc-sublink"
                              to={`/angebote/${encodeURIComponent(offer.replacedByOfferBusinessKey)}/bearbeiten`}
                            >
                              Ersatzangebot öffnen
                            </Link>
                          </>
                        )}
                      </span>
                    </div>

                    <span className="wm-doc-cell" data-label="Kundennr.">
                      {customer?.customerNumber?.replace(/^KD-(\d+)-(\d+)$/, "$1$2") || "–"}
                    </span>
                    <span className="wm-doc-cell" data-label="Angebotsnr.">
                      {offer.offerNumber || "–"}
                    </span>
                    <span className="wm-doc-cell" data-label="Erstellt">
                      {formatDate(offer.createdAt)}
                    </span>
                    <span className="wm-doc-cell" data-label="Status">
                      <span className={`wm-document-status wm-status-${offer.status.toLowerCase()}`}>
                        {statusLabel(offer.status)}
                      </span>
                    </span>
                    <span className="wm-doc-cell wm-doc-amount" data-label="Betrag">
                      {formatGrossPrice(offer.gesamtPreis)}
                    </span>

                    <span className="wm-doc-actions">
                      <button
                        type="button"
                        className="wm-offer-decision wm-offer-decision-duplicate"
                        title="Angebot duplizieren"
                        aria-label={`${offer.title || "Angebot"} duplizieren`}
                        disabled={duplicatingOffer !== null}
                        onClick={() => void createOfferDuplicate(offer)}
                      >
                        <Copy size={15} aria-hidden="true" />
                      </button>
                      <button
                        type="button"
                        className="wm-offer-decision wm-offer-decision-accept"
                        title="Als angenommen markieren"
                        aria-label={`${offer.title || "Angebot"} als angenommen markieren`}
                        disabled={
                          pendingDecision !== null
                          || !["ENTWURF", "VERSENDET", "ABGELEHNT"].includes(offer.status)
                        }
                        onClick={() => openDecisionDialog(offer, "ANGENOMMEN")}
                      >
                        <Check size={16} aria-hidden="true" />
                      </button>
                      <button
                        type="button"
                        className="wm-offer-decision wm-offer-decision-reject"
                        title="Als abgelehnt markieren"
                        aria-label={`${offer.title || "Angebot"} als abgelehnt markieren`}
                        disabled={
                          pendingDecision !== null
                          || !["ENTWURF", "VERSENDET", "ANGENOMMEN"].includes(offer.status)
                        }
                        onClick={() => openDecisionDialog(offer, "ABGELEHNT")}
                      >
                        <X size={16} aria-hidden="true" />
                      </button>
                      <button
                        type="button"
                        className="wm-offer-decision wm-offer-decision-reject wm-offer-decision-delete"
                        title={offer.status === "ENTWURF" ? "Entwurf löschen" : "Nur Entwürfe können gelöscht werden"}
                        aria-label={`${offer.title || "Angebot"} löschen`}
                        disabled={deletingOffer || offer.status !== "ENTWURF"}
                        onClick={() => {
                          setDeleteError("");
                          setOfferToDelete(offer);
                        }}
                      >
                        <Trash2 size={15} aria-hidden="true" />
                      </button>
                    </span>

                    {rejectionComment && (
                      <p className="wm-doc-comment">Kundenkommentar: {rejectionComment}</p>
                    )}
                  </li>
                );
              })}
            </ul>
          </div>
        ) : (
<<<<<<< HEAD
          <ul className="wm-document-items">
            {filteredInvoices.map((invoice) => {
              const offer = offersByKey.get(invoice.offerBusinessKey);
              const status = invoiceStatus(invoice);
              const customer = offer
                ? customersById.get(String(offer.customerId))
                : undefined;
=======
          <div className="wm-doc-table">
            <div className="wm-doc-head wm-doc-grid-invoice" aria-hidden="true">
              <span>Rechnung</span>
              <span>Kundennr.</span>
              <span>Rechnungsnr.</span>
              <span>Erstellt</span>
              <span>Status</span>
              <span className="wm-doc-right">Betrag</span>
            </div>
            <ul className="wm-doc-list">
              {filteredInvoices.map((invoice) => {
                const offer = offersByKey.get(invoice.offerBusinessKey);
                const customer = offer
                  ? customersById.get(String(offer.customerId))
                  : undefined;
                const subtitle = [invoiceCustomerLabel(invoice), customer?.companyName?.trim()]
                  .filter(Boolean)
                  .join(" · ");
>>>>>>> f6b751ae620a28075c7fa92ae508d5d8f24ea15b

                return (
                  <li key={invoice.id} className="wm-doc-row wm-doc-grid-invoice">
                    <div className="wm-doc-main">
                      <Link className="wm-doc-title" to={`/rechnungen/${invoice.id}/bearbeiten`}>
                        {offer?.title || `Rechnung ${invoice.rechnungsnummer ?? ""}`.trim()}
                      </Link>
                      <span className="wm-doc-sub">{subtitle}</span>
                    </div>

                    <span className="wm-doc-cell" data-label="Kundennr.">
                      {customer?.customerNumber?.replace(/^KD-(\d+)-(\d+)$/, "$1$2") || "–"}
                    </span>
                    <span className="wm-doc-cell" data-label="Rechnungsnr.">
                      {invoice.rechnungsnummer || "–"}
                    </span>
                    <span className="wm-doc-cell" data-label="Erstellt">
                      {formatDate(invoice.createdAt)}
                    </span>
<<<<<<< HEAD

                    <span className="wm-offer-document-meta">
                      <small>Status</small>
                      <span className={`wm-document-status wm-status-${status.toLowerCase()}`}>
                        {statusLabel(status)}
=======
                    <span className="wm-doc-cell" data-label="Status">
                      <span className="wm-document-status">
                        {statusLabel(invoiceStatus(invoice))}
>>>>>>> f6b751ae620a28075c7fa92ae508d5d8f24ea15b
                      </span>
                    </span>
                    <span className="wm-doc-cell wm-doc-amount" data-label="Betrag">
                      {formatGrossPrice(invoice.gesamtPreis)}
                    </span>
                  </li>
                );
              })}
            </ul>
          </div>
        )}
      </section>

      {deleteError && (
        <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">
          {deleteError}
        </p>
      )}

      {offerToDelete && (
        <ConfirmationDialog
          title="Angebotsentwurf löschen?"
          description={`„${offerToDelete.title || "Angebot"}“ wird endgültig gelöscht.`}
          confirmLabel="Löschen"
          onCancel={() => setOfferToDelete(null)}
          onConfirm={() => void removeOfferDraft(offerToDelete)}
        />
      )}

      <dialog
        ref={decisionDialogRef}
        aria-labelledby="wm-decision-title"
        aria-describedby="wm-decision-description"
        onClose={() => setDecisionToConfirm(null)}
        style={{
          margin: "auto",
          width: "min(28rem, calc(100vw - 2rem))",
          padding: "1.5rem",
          border: "1px solid #d5d4d8",
          borderRadius: "12px",
          color: "#291741",
        }}
      >
        <h2 id="wm-decision-title">Angebotsstatus ändern</h2>
        {decisionToConfirm && (
          <p id="wm-decision-description">
            Soll „{decisionToConfirm.offer.title || "Angebot"}“ als{" "}
            <strong>
              {decisionToConfirm.status === "ANGENOMMEN" ? "angenommen" : "abgelehnt"}
            </strong>{" "}
            gekennzeichnet werden?
          </p>
        )}
        <div style={{ display: "flex", justifyContent: "flex-end", gap: "0.5rem", marginTop: "1rem" }}>
          <button
            type="button"
            className="wm-button wm-button-secondary"
            autoFocus
            onClick={() => decisionDialogRef.current?.close()}
          >
            Abbrechen
          </button>
          <button
            type="button"
            className="wm-button wm-button-primary"
            disabled={!decisionToConfirm || pendingDecision !== null}
            onClick={() => {
              if (!decisionToConfirm) return;
              const { offer, status } = decisionToConfirm;
              decisionDialogRef.current?.close();
              void recordDecision(offer, status);
            }}
          >
            Bestätigen
          </button>
        </div>
      </dialog>
    </div>
  );
}