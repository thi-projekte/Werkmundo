import { discountAmount, discountLabel, roundMoney, type Discount } from "../../Model/document/discount";
import {
  getCatalogItem,
  searchCatalogItems,
  type CatalogSearchItem,
} from "../../infrastructure/api/catalogApi";
import "../dashboard/components/dashboard.css";
import "./offerReview.css";
import  OfferSendDialog from "./OfferSendDialog";
import DocumentSendChannelDialog from "../document/DocumentSendChannelDialog";
import { useEffect, useMemo, useRef, useState, type MouseEvent } from "react";
import ConfirmationDialog from "../document/ConfirmationDialog";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ApiError } from "../../infrastructure/http/apiClient";
import { ProfileSelect } from "../dashboard/components/ProfileSelect";
import {
  ArrowDownToLine,
  ChevronDown,
  FileText,
  Plus,
  Send,
  Trash2,
  UserRound,
} from "lucide-react";
import {
  getOffer,
  confirmOfferMailDispatch,
  updateDraftPositions,
  updateOfferTitle,
  reserveOfferMailDispatchNumber,
  type DraftPositionInput,
  type OfferPosition,
  type OfferRecord,
} from "../../infrastructure/api/offerApi";
import {
  createInvoice,
  fetchDocumentPdf,
  getInvoices,
  getOfferDocumentMetadata,
  grantOfferPdfAccess,
  generateOfferDocument,
  previewOfferDocument,
  shareOffer,
  getDocumentSendAttempts,
  type DocumentSendAttempt,
  type InvoiceIssuer,
  type OfferDocumentSnapshot,
} from "../../infrastructure/api/documentApi";
import {
  getCurrentUser,
  getCustomer,
  type CustomerProfile,
  type UserProfile,
} from "../../infrastructure/api/userApi";
import {
  COMPANY_SETUP_STORAGE_KEY,
  type CompanySetupForm,
} from "../../Model/onboarding/setupForms";
import { getUserScopedStorageKey } from "../../infrastructure/storage/userStorage";

type EditablePosition = {
  id?: number;
  discountRate?: number | null;
  type: string;
  key: string;
  bezeichnung: string;
  menge: string;
  einheit: string;
  einzelPreis: string;
};

type OfferDocumentParties = {
  issuer: InvoiceIssuer;
  companyEmail?: string;
  companyPhoneNumber?: string;
  customer: InvoiceIssuer;
  recipientEmail: string;
};

const POSITION_UNITS: [string, string][] = [
  ["Stk.", "Stk."],
  ["Std.", "Std."],
  ["m", "m"],
  ["m²", "m²"],
];

function positionUnitValue(unit: string): string {
  return !unit || unit === "Stück" || unit === "Stk" ? "Stk." : unit;
}

function positionUnitOptions(unit: string): [string, string][] {
  const value = positionUnitValue(unit);
  return POSITION_UNITS.some(([option]) => option === value)
    ? POSITION_UNITS
    : [[value, value], ...POSITION_UNITS];
}

function toEditablePosition(position: OfferPosition, index: number): EditablePosition {
  return {
    id: position.id,
    discountRate: position.discountRate ?? null,
    type: position.type || "OTHER",
    key: String(position.id ?? index),
    bezeichnung: position.bezeichnung ?? "",
    menge: String(position.menge ?? 1),
    einheit: position.einheit ?? "Stk.",
    einzelPreis: String(position.einzelPreis ?? ""),
  };
}

function positionDiscount(position: EditablePosition): number {
  const net = roundMoney(parseAmount(position.menge) * parseAmount(position.einzelPreis));
  return roundMoney(net * (position.discountRate ?? 0) / 100);
}

function parseAmount(value: string): number {
  const parsed = Number(value.trim().replace(",", "."));
  return Number.isFinite(parsed) ? parsed : 0;
}

function formatOfferValidUntil(createdAt?: string): string {
  if (!createdAt) return "–";

  const date = new Date(`${createdAt.slice(0, 10)}T00:00:00Z`);
  if (Number.isNaN(date.getTime())) return "–";

  date.setUTCDate(date.getUTCDate() + 30);
  return date.toLocaleDateString("de-DE", { timeZone: "UTC" });
}

function money(value: number): string {
  return new Intl.NumberFormat("de-DE", {
    style: "currency",
    currency: "EUR",
  }).format(value);
}

function partyDetails(profile: CustomerProfile | UserProfile): InvoiceIssuer {
  const companyEmail = "companyEmail" in profile ? profile.companyEmail : undefined;
  return {
    name: profile.companyName || [profile.firstName, profile.lastName].filter(Boolean).join(" "),
    address: [
      [profile.street, profile.houseNumber].filter(Boolean).join(" "),
      [profile.zipCode, profile.city].filter(Boolean).join(" "),
      profile.country,
    ].filter(Boolean).join(", "),
    email: companyEmail || profile.email,
    customerNumber: "customerNumber" in profile ? profile.customerNumber : undefined,
  };
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function storedCompanyDetails(): Partial<CompanySetupForm> {
  const stored = sessionStorage.getItem(getUserScopedStorageKey(COMPANY_SETUP_STORAGE_KEY));
  if (!stored) return {};

  let value: unknown;
  try {
    value = JSON.parse(stored);
  } catch {
    throw new Error("Gespeicherte Unternehmensdaten sind ungültig.");
  }
  if (!isRecord(value)) {
    throw new Error("Gespeicherte Unternehmensdaten sind ungültig.");
  }

  const text = (field: string) => typeof value[field] === "string" ? value[field] : undefined;
  return {
    companyName: text("companyName"),
    email: text("email"),
    phone: text("phone"),
    street: text("street"),
    postalCode: text("postalCode"),
    city: text("city"),
    country: text("country"),
  };
}

function issuerDetails(profile: UserProfile): InvoiceIssuer {
  const company = storedCompanyDetails();
  const street = company.street || profile.street;
  return {
    name: company.companyName || profile.companyName || [profile.firstName, profile.lastName].filter(Boolean).join(" "),
    address: [
      [street, company.street ? undefined : profile.houseNumber].filter(Boolean).join(" "),
      [company.postalCode || profile.zipCode, company.city || profile.city].filter(Boolean).join(" "),
      company.country || profile.country,
    ].filter(Boolean).join(", "),
    email: company.email || profile.companyEmail || profile.email,
  };
}

function createOfferSnapshot(
  offer: OfferRecord,
  positions: EditablePosition[],
  parties: OfferDocumentParties,
): OfferDocumentSnapshot {
  if (!offer.createdAt) throw new Error("Das Angebotsdatum fehlt.");

  const items = positions.map((position) => ({
    type: position.type,
    discountRate: position.discountRate ?? null,
    description: position.bezeichnung.trim(),
    quantity: Number(position.menge.trim().replace(",", ".")),
    unit: position.einheit.trim(),
    unitPrice: Number(position.einzelPreis.trim().replace(",", ".")),
  }));
  if (
    items.some((item) =>
      !item.description ||
      !item.unit ||
      !Number.isFinite(item.quantity) ||
      item.quantity <= 0 ||
      !Number.isFinite(item.unitPrice) ||
      item.unitPrice < 0
    )
  ) {
    throw new Error("Bitte prüfe die Angebotspositionen.");
  }

  const documentItems = items.map((item) => ({
    ...item,
    lineTotal: roundMoney(item.quantity * item.unitPrice),
  }));
  const deduction = offer.discount
    ? discountAmount(offer.discount, documentItems.map((item) => ({
        type: item.type,
        positionsPreis: item.lineTotal,
      })))
    : roundMoney(positions.reduce((sum, position) => sum + positionDiscount(position), 0));
  const netAmount = roundMoney(documentItems.reduce((sum, item) => sum + item.lineTotal, 0) - deduction);
  const taxAmount = roundMoney(netAmount * 0.19);

  return {
    discount: offer.discount,
    documentDate: offer.createdAt.slice(0, 10),
    referenceNumber: offer.offerNumber || "ENTWURF",
    projectName: offer.title?.trim() || undefined,
    issuer: parties.issuer,
    customer: parties.customer,
    items: documentItems,
    netAmount,
    taxLines: [{ label: "MwSt.", rate: 19, amount: taxAmount }],
    totalAmount: roundMoney(netAmount + taxAmount),
    currency: "EUR",
    notes: [
      !offer.offerNumber
        ? "ENTWURF: Noch keine Angebotsnummer vergeben."
        : null,
      !items.length
        ? "Keine Angebotspositionen vorhanden. Dieses Dokument ist nicht versandfertig."
        : null,
    ].filter(Boolean).join(" ") || undefined,
  };
}

async function getStoredOfferDocumentId(
  businessKey: string,
  sendAttempts: DocumentSendAttempt[],
): Promise<string> {
  const firstSuccessfulSend = sendAttempts
    .filter((attempt) => attempt.result === "SENT")
    .sort((left, right) => left.attemptedAt.localeCompare(right.attemptedAt))[0];
  return firstSuccessfulSend?.documentId
    ?? (await getOfferDocumentMetadata(businessKey)).documentId;
}

async function loadSentOfferPdf(
  businessKey: string,
  sendAttempts: DocumentSendAttempt[],
): Promise<Blob> {
  return fetchDocumentPdf(await getStoredOfferDocumentId(businessKey, sendAttempts));
}

export function OfferReviewView() {
  const { businessKey = "" } = useParams();
  const navigate = useNavigate();
  const [confirmation, setConfirmation] = useState<{
    title: string;
    description: string;
    confirmLabel: string;
    onConfirm: () => void;
  } | null>(null);
  const [offer, setOffer] = useState<OfferRecord | null>(null);
  const [discount, setDiscount] = useState<Discount | null>(null);
  const [pendingDiscounts, setPendingDiscounts] = useState<Record<string, string>>({});
  const [projectName, setProjectName] = useState("");
  const [positions, setPositions] = useState<EditablePosition[]>([]);
  const [originalPositions, setOriginalPositions] = useState<EditablePosition[]>([]);
  const [documentParties, setDocumentParties] = useState<OfferDocumentParties | null>(null);
  const [loading, setLoading] = useState(true);
  const [sending, setSending] = useState(false);
  const [sendDialogOpen, setSendDialogOpen] = useState(false);
  const [sendChannelOpen, setSendChannelOpen] = useState(false);
  const [mailError, setMailError] = useState("");
  const [sendAttempts, setSendAttempts] = useState<DocumentSendAttempt[]>([]);
  const [sendHistoryError, setSendHistoryError] = useState("");
  const attemptIdRef = useRef<string | null>(null);
  const pendingNewPositionFocusRef = useRef(false);
  const lastPositionDescriptionRef = useRef<HTMLInputElement>(null);
  const nextNewPositionIdRef = useRef(0);
  const [creatingInvoice, setCreatingInvoice] = useState(false);
  const [invoiceFeedback, setInvoiceFeedback] = useState("");
  const [saving, setSaving] = useState(false);
  const [generatingPdf, setGeneratingPdf] = useState(false);
  const [previewLoading, setPreviewLoading] = useState(false);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [pdfUrl, setPdfUrl] = useState<string | null>(null);
  const [catalogField, setCatalogField] = useState<{
    key: string;
    query: string;
  } | null>(null);
  const [catalogSearch, setCatalogSearch] = useState<{
    field: typeof catalogField;
    results: CatalogSearchItem[];
    message: string;
  } | null>(null);
  const [catalogAdding, setCatalogAdding] = useState(false);
  const hasSuccessfulSend = sendAttempts.some((attempt) => attempt.result === "SENT");
  const sentOffer = hasSuccessfulSend || [
    "VERSENDET",
    "ERSETZT",
    "ANGENOMMEN",
    "ABGELEHNT",
    "AENDERUNG_GEWUENSCHT",
  ].includes(offer?.status ?? "");

  useEffect(() => {
    let active = true;
    setLoading(true);
    setOffer(null);
    setProjectName("");
    setPositions([]);
    setOriginalPositions([]);
    setDocumentParties(null);
    setPdfUrl(null);
    setError("");
    setNotice("");
    setSendAttempts([]);
    setSendHistoryError("");
    attemptIdRef.current = null;

    void (async () => {
      try {
        const loadedOffer = await getOffer(businessKey);
        if (!active) return;
        const loadedPositions = (loadedOffer.positions ?? []).map(toEditablePosition);
        setOffer(loadedOffer);
        setDiscount(loadedOffer.discount ?? null);
        setProjectName(loadedOffer.title ?? "");
        setPositions(loadedPositions);
        setOriginalPositions(loadedPositions);
        try {
          setSendAttempts(await getDocumentSendAttempts("OFFER", businessKey));
        } catch (historyError: unknown) {
          if (active) {
            setSendHistoryError(
              historyError instanceof Error
                ? `Versandhistorie konnte nicht geladen werden: ${historyError.message}`
                : "Versandhistorie konnte nicht geladen werden.",
            );
          }
        }
      } catch (loadError: unknown) {
        if (active) {
          setError(
            loadError instanceof Error
              ? `Angebot konnte nicht geladen werden: ${loadError.message}`
              : "Angebot konnte nicht geladen werden.",
          );
        }
      } finally {
        if (active) setLoading(false);
      }
    })();

    return () => {
      active = false;
    };
  }, [businessKey]);

  // The process engine may return IN_BEARBEITUNG before the KI callback arrives.
  // Refresh only while that status is read-only, never overwrite edits in an ENTWURF.
  useEffect(() => {
    if (offer?.status !== "IN_BEARBEITUNG" || offer.businessKey !== businessKey) return;
    let active = true;
    let timer: number | undefined;
    const poll = async () => {
      try {
        const updated = await getOffer(businessKey);
        if (!active) return;
        if (updated.status !== "IN_BEARBEITUNG") {
          const loaded = (updated.positions ?? []).map(toEditablePosition);
          setOffer(updated);
          setPositions(loaded);
          setOriginalPositions(loaded);
          setDiscount(updated.discount ?? null);
          setProjectName(updated.title ?? "");
          return;
        }
      } catch {
        // Temporary backend/network failures can be retried while the page is open.
      }
      if (active) timer = window.setTimeout(() => void poll(), 3000);
    };
    timer = window.setTimeout(() => void poll(), 3000);
    return () => { active = false; window.clearTimeout(timer); };
  }, [businessKey, offer?.status, offer?.businessKey]);

  useEffect(() => {
    if (!pendingNewPositionFocusRef.current) return;
    pendingNewPositionFocusRef.current = false;
    const frame = window.requestAnimationFrame(() => {
      lastPositionDescriptionRef.current?.scrollIntoView({ block: "center", behavior: "smooth" });
      lastPositionDescriptionRef.current?.focus();
    });
    return () => window.cancelAnimationFrame(frame);
  }, [positions.length]);

  const customerId = offer?.customerId;

  useEffect(() => {
    let active = true;
    setDocumentParties(null);
    const numericCustomerId = Number(customerId);
    if (!customerId || !Number.isSafeInteger(numericCustomerId) || numericCustomerId < 1) {
      setPreviewLoading(false);
      return () => {
        active = false;
      };
    }

    void Promise.all([getCustomer(numericCustomerId), getCurrentUser()])
      .then(([customer, profile]) => {
        if (active) {
          setDocumentParties({
            issuer: issuerDetails(profile),
            companyEmail: storedCompanyDetails().email?.trim()
              || profile.companyEmail?.trim()
              || undefined,
            companyPhoneNumber: storedCompanyDetails().phone?.trim()
              || profile.companyPhoneNumber?.trim()
              || undefined,
            customer: partyDetails(customer),
            recipientEmail: customer.email,
          });
        }
      })
      .catch((loadError: unknown) => {
        if (active) {
          setError(
            loadError instanceof Error
              ? `Kunden- oder Absenderdaten konnten nicht geladen werden: ${loadError.message}`
              : "Kunden- oder Absenderdaten konnten nicht geladen werden.",
          );
        }
      });

    return () => {
      active = false;
    };
  }, [customerId]);

  useEffect(() => () => {
    if (pdfUrl) URL.revokeObjectURL(pdfUrl);
  }, [pdfUrl]);

  useEffect(() => {
    const currentOffer = offer;
    const parties = documentParties;
    if (loading || !currentOffer || (!sentOffer && !parties)) return;
    let active = true;
    setPreviewLoading(true);
    const renderPreview = async () => {
      try {
        let pdf: Blob;
        if (sentOffer) {
          pdf = await loadSentOfferPdf(businessKey, sendAttempts);
        } else {
          if (!parties) {
            throw new Error("Kunden- oder Absenderdaten sind noch nicht geladen.");
          }
          pdf = await previewOfferDocument(
            businessKey,
            createOfferSnapshot({...currentOffer, discount}, positions, parties),
          );
        }
        if (active) {
          setPdfUrl(URL.createObjectURL(pdf));
          setError("");
        }
      } catch (previewError: unknown) {
        if (active) {
          setPdfUrl(null);
          setError(
            previewError instanceof Error
              ? `Vorschau konnte nicht geladen werden: ${previewError.message}`
              : "Vorschau konnte nicht geladen werden.",
          );
        }
      } finally {
        if (active) setPreviewLoading(false);
      }
    };

    if (sentOffer) {
      void renderPreview();
      return () => {
        active = false;
      };
    }

    const timeout = window.setTimeout(() => {
      void renderPreview();
    }, 350);

    return () => {
      active = false;
      window.clearTimeout(timeout);
    };
  }, [businessKey, documentParties, loading, offer, positions, discount, sendAttempts, sentOffer]);

  const subtotal = useMemo(
    () => positions.reduce(
      (sum, position) => sum + roundMoney(parseAmount(position.menge) * parseAmount(position.einzelPreis)),
      0,
    ),
    [positions],
  );
  const deduction = discount
    ? discountAmount(discount, positions.map((position) => ({
        type: position.type,
        positionsPreis: roundMoney(parseAmount(position.menge) * parseAmount(position.einzelPreis)),
      })))
    : roundMoney(positions.reduce((sum, position) => sum + positionDiscount(position), 0));
  const total = roundMoney(subtotal - deduction);
  const hasUnsavedChanges = useMemo(
    () => JSON.stringify(positions) !== JSON.stringify(originalPositions) || JSON.stringify(discount) !== JSON.stringify(offer?.discount ?? null),
    [positions, originalPositions, discount, offer?.discount],
  );
  const busy = saving || sending || generatingPdf;
  const editable = offer?.status === "ENTWURF" && !sentOffer && !busy;
  const initialSendAllowed = !sentOffer
    && (offer?.status === "ENTWURF" || offer?.status === "VERSANDBEREIT");
  const resendAllowed = sentOffer && offer?.status !== "ERSETZT";
  const sendBlockedReason = initialSendAllowed || resendAllowed
    ? undefined
    : "Dieses Angebot ist nicht mehr zum Versand freigegeben.";
  const latestSendAttempt = sendAttempts[0];
  const sendInProgress = latestSendAttempt?.result === "IN_PROGRESS";

  useEffect(() => {
    const query = catalogField?.query.trim() ?? "";
    if (!editable || query.length < 2) return;

    let active = true;
    const timer = window.setTimeout(async () => {
      try {
        const results = await searchCatalogItems(query);
        if (active) {
          setCatalogSearch({
            field: catalogField,
            results,
            message: results.length ? "" : "Keine passenden Katalogartikel gefunden.",
          });
        }
      } catch {
        if (active) {
          setCatalogSearch({
            field: catalogField,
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

  const selectCatalogItem = async (positionKey: string, articleId: string) => {
    if (!editable || catalogAdding) return;

    setCatalogAdding(true);
    setError("");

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

      setPositions((current) =>
        current.map((position) =>
          position.key === positionKey
            ? {
                ...position,
                type: "MATERIAL",
                bezeichnung: item.name,
                einheit: item.unit,
                einzelPreis: netPrice,
              }
            : position,
        ),
      );
      setCatalogField(null);
      setNotice(netPrice === "" ? "Bitte trage den Nettoeinzelpreis in Euro ein." : "");
    } catch {
      setError("Der ausgewählte Artikel konnte nicht geladen werden.");
    } finally {
      setCatalogAdding(false);
    }
  };

  const updatePosition = (key: string, field: keyof EditablePosition, value: string) => {
    setPositions((current) =>
      current.map((position) =>
        position.key === key ? { ...position, [field]: value } : position,
      ),
    );
    setNotice("");
  };

  const addPosition = () => {
    if (!editable) return;
    pendingNewPositionFocusRef.current = true;
    const newPosition: EditablePosition = {
      type: "OTHER",
      key: `new-${nextNewPositionIdRef.current++}`,
      bezeichnung: "",
      menge: "1",
      einheit: "Stk.",
      einzelPreis: "0,00",
    };
    setPositions((current) => [...current, newPosition]);
    setNotice("");
  };

  const removePosition = (key: string) => {
    setPositions((current) => current.filter((position) => position.key !== key));
    setNotice("");
  };


  function requestRemovePosition(key: string) {
    if (!editable) return;
    const position = positions.find((item) => item.key === key);
    if (!position) return;
    const isEmptyNewPosition = position.key.startsWith("new-")
      && !originalPositions.some((item) => item.key === key)
      && !position.bezeichnung.trim()
      && position.menge === "1"
      && position.einheit === "Stk."
      && position.einzelPreis === "0,00";
    if (isEmptyNewPosition) {
      removePosition(key);
      return;
    }
    setConfirmation({
      title: "Position entfernen?",
      description: "Die Position wird aus dem Angebotsentwurf entfernt.",
      confirmLabel: "Entfernen",
      onConfirm: () => removePosition(key),
    });
  }

  function requestNavigation(event: MouseEvent<HTMLAnchorElement>, destination: string) {
    if (!hasUnsavedChanges || event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    setConfirmation({
      title: "Änderungen verwerfen?",
      description: "Nicht gespeicherte Änderungen gehen verloren, wenn du diese Seite verlässt.",
      confirmLabel: "Verwerfen",
      onConfirm: () => navigate(destination),
    });
  }

  const persistProjectName = async (): Promise<OfferRecord | null> => {
    if (!offer || offer.status !== "ENTWURF") return offer;
    const title = projectName.trim();
    if (title === (offer.title ?? "")) return offer;

    try {
      const updatedOffer = await updateOfferTitle(businessKey, title);
      setOffer(updatedOffer);
      setProjectName(updatedOffer.title ?? "");
      setNotice("Projekt/Betreff gespeichert.");
      setError("");
      return updatedOffer;
    } catch (failure: unknown) {
      setError(failure instanceof Error ? failure.message : "Projekt/Betreff konnte nicht gespeichert werden.");
      return null;
    }
  };


  const saveDraft = async () => {
    if (busy) return;
    setError("");
    setNotice("");
    if (offer?.status !== "ENTWURF") {
      setError("Positionen können nur im Entwurfsstatus gespeichert werden.");
      return;
    }
    if (!await persistProjectName()) return;

    const inputs: DraftPositionInput[] = positions.map((position) => ({
      id: position.id,
      discountRate: position.discountRate ?? null,
      type: position.type,
      bezeichnung: position.bezeichnung.trim(),
      menge: Number(position.menge.trim().replace(",", ".")),
      einheit: position.einheit.trim(),
      einzelPreis: position.einzelPreis.trim()
        ? Number(position.einzelPreis.trim().replace(",", "."))
        : Number.NaN,
    }));
    if (
      inputs.some((position) =>
        !position.bezeichnung ||
        !position.einheit ||
        !Number.isFinite(position.menge) ||
        position.menge <= 0 ||
        !Number.isFinite(position.einzelPreis) ||
        position.einzelPreis < 0
      )
    ) {
      setError("Bitte prüfe Bezeichnung, Einheit, Menge und Nettoeinzelpreis.");
      return;
    }

    setSaving(true);
    try {
      const updatedOffer = await updateDraftPositions(businessKey, inputs, discount);
      const savedPositions = (updatedOffer.positions ?? []).map(toEditablePosition);
      setOffer(updatedOffer);
      setPositions(savedPositions);
      setOriginalPositions(savedPositions);
      setNotice("Der Angebotsentwurf wurde gespeichert.");
    } catch (failure: unknown) {
      setError(failure instanceof Error ? failure.message : "Speichern fehlgeschlagen.");
    } finally {
      setSaving(false);
    }
  };

  const mailBlockedReason =
    sendBlockedReason
    || (sendInProgress ? "Für dieses Angebot läuft bereits ein Versand." : undefined)
    || (!resendAllowed && !documentParties?.recipientEmail?.trim()
      ? "Beim Kunden ist keine E-Mail-Adresse hinterlegt."
      : resendAllowed && !offer?.annahmeToken
        ? "Für dieses Angebot fehlt der Kundenlink."
        : undefined);

  async function prepareOfferDispatch(
    titledOffer: OfferRecord,
    documentParties: OfferDocumentParties,
    replaceOriginal: boolean,
  ) {
    const prepared = await reserveOfferMailDispatchNumber(businessKey, replaceOriginal);
    const snapshotReference = prepared.snapshot.reference;

    const numberedOffer = {
      ...titledOffer,
      offerNumber: prepared.offerNumber,
      annahmeToken: prepared.annahmeToken,
      customerId: prepared.snapshot.customerId,
      discount: prepared.snapshot.discount,
    };

    const preparedPositions = prepared.snapshot.positions.map(toEditablePosition);
    const customer = prepared.snapshot.kundendaten;
    const preparedParties = {
      ...documentParties,
      customer: {
        name: [customer.vorname, customer.nachname].filter(Boolean).join(" "),
        address: [customer.strasse, customer.hausnummer, customer.plz, customer.ort]
          .filter(Boolean)
          .join(", "),
        email: customer.email || "",
        customerNumber: customer.kundennummer,
      },
      recipientEmail: customer.email || "",
    };

    setOffer(numberedOffer);
    setDiscount(prepared.snapshot.discount ?? null);
    setPositions(preparedPositions);
    setOriginalPositions(preparedPositions);
    setDocumentParties(preparedParties);

    const document = await generateOfferDocument(
      businessKey,
      createOfferSnapshot(numberedOffer, preparedPositions, preparedParties),
      prepared.snapshot.customerId,
      preparedParties.recipientEmail,
    );
    return { numberedOffer, snapshotReference, documentId: document.documentId };
  }

  async function customerLinkWithPdf(record: OfferRecord, documentId: string): Promise<string> {
    if (!record.annahmeToken) throw new Error("Für dieses Angebot fehlt der Kundenlink.");
    const token = record.snapshotReference
      ? `${record.annahmeToken}~${record.snapshotReference}`
      : record.annahmeToken;
    const link = new URL(`/angebote/annahme/${encodeURIComponent(token)}`, window.location.origin);
    link.searchParams.set("pdf", await grantOfferPdfAccess(documentId));
    return link.toString();
  }

  async function releaseOfferForExternalSharing() {
    if (!offer || !documentParties || !initialSendAllowed || busy || hasUnsavedChanges || !positions.length) {
      throw new Error("Speichern Sie zuerst das Angebot und prüfen Sie die Kundendaten.");
    }
    const titledOffer = await persistProjectName();
    if (!titledOffer) throw new Error("Der Angebotsbetreff konnte nicht gespeichert werden.");
    const { numberedOffer, snapshotReference, documentId } =
      await prepareOfferDispatch(titledOffer, documentParties, false);
    const releasedOffer = { ...numberedOffer, snapshotReference, status: "VERSENDET" as const };
    const customerLink = await customerLinkWithPdf(releasedOffer, documentId);
    await confirmOfferMailDispatch(businessKey, {
      snapshotReference,
      companyEmail: documentParties.companyEmail,
      companyPhoneNumber: documentParties.companyPhoneNumber,
      externalShare: true,
    });
    setOffer(releasedOffer);
    return customerLink;
  }

  const send = async (replaceOriginal: boolean) => {
    if (
      busy || !offer || mailBlockedReason
      || !positions.length || hasUnsavedChanges
    ) return;
    if (!resendAllowed && (!offer.customerId || !documentParties)) return;

    if (
      latestSendAttempt?.result === "UNKNOWN" &&
      !window.confirm(
        "Der vorherige Versandstatus ist unklar. Die E-Mail könnte bereits zugestellt worden sein. Trotzdem erneut senden?",
      )
    ) return;
    setSending(true);
    setMailError("");
    setNotice("");

    try {
      const titledOffer = await persistProjectName();
      if (!titledOffer) return;
      let numberedOffer = titledOffer;
      let documentId: string;

      let snapshotReference: string | undefined;

      if (latestSendAttempt?.result === "UNKNOWN") {
        documentId = latestSendAttempt.documentId;
        if (replaceOriginal) {
          if (!offer.sourceOfferBusinessKey) {
            throw new Error("Das Ursprungsangebot fehlt.");
          }

          const original = await getOffer(offer.sourceOfferBusinessKey);
          if (!["VERSENDET", "AENDERUNG_GEWUENSCHT"].includes(original.status)) {
            throw new Error("Das Ursprungsangebot ist nicht mehr offen und kann nicht ersetzt werden.");
          }
        }

        if (!resendAllowed) {
          if (!offer.snapshotReference) {
            throw new Error("Der ursprüngliche Angebotsstand fehlt. Der Versand wurde nicht wiederholt.");
          }
          snapshotReference = offer.snapshotReference;
        }
      } else if (resendAllowed) {
        documentId = await getStoredOfferDocumentId(businessKey, sendAttempts);
      } else {
        if (!documentParties) {
          throw new Error("Kunden- oder Absenderdaten sind noch nicht geladen.");
        }
        ({ numberedOffer, snapshotReference, documentId } =
          await prepareOfferDispatch(titledOffer, documentParties, replaceOriginal));
      }

      const accessToken = numberedOffer.annahmeToken;
      if (!accessToken) {
        throw new Error("Für dieses Angebot konnte kein Kundenlink erstellt werden.");
      }

      const linkSnapshotReference = snapshotReference ?? offer.snapshotReference;
      const customerToken = linkSnapshotReference
        ? `${accessToken}~${linkSnapshotReference}`
        : accessToken;

      const accessLink = new URL(
        `/angebote/annahme/${encodeURIComponent(customerToken)}`,
        window.location.origin,
      ).toString();

      const attemptId = attemptIdRef.current ?? crypto.randomUUID();
      attemptIdRef.current = attemptId;

      const attempt = await shareOffer(businessKey, accessLink, documentId, {
        attemptId,
        resend: sendAttempts.length > 0 || resendAllowed,
      });

      attemptIdRef.current = null;
      setSendAttempts((current) => [
        attempt,
        ...current.filter((existing) => existing.attemptId !== attempt.attemptId),
      ]);

      if (attempt.result === "IN_PROGRESS") {
        setMailError("Ein Versand läuft bereits.");
        return;
      }
      if (attempt.result === "UNKNOWN") {
        setMailError("Der Versandstatus ist unklar. Prüfe, ob die E-Mail angekommen ist.");
        return;
      }
      if (attempt.result !== "SENT") {
        setMailError(attempt.errorMessage || "Der Versand ist fehlgeschlagen.");
        return;
      }

      setSendDialogOpen(false);

      if (snapshotReference !== undefined) {
                try {
          await confirmOfferMailDispatch(businessKey, {
            snapshotReference,
            replaceOriginal,
            companyEmail: documentParties?.companyEmail,
            companyPhoneNumber: documentParties?.companyPhoneNumber,
          });
        } catch (failure: unknown) {
          const refreshedOffer = await getOffer(businessKey).catch(() => null);
          if (refreshedOffer) {
            setOffer(refreshedOffer);
          }

          const message = failure instanceof Error ? failure.message : "Unbekannter Fehler.";
          setError(
            refreshedOffer?.status === "VERSENDET"
              ? message
              : `Die E-Mail wurde versendet. Der aktuelle Angebotsstatus konnte nicht bestätigt werden. ${message} Bitte das Angebot nicht erneut senden.`,
          );
          return;
        }
        setOffer({
          ...numberedOffer,
          snapshotReference,
          status: "VERSENDET",
        });
      }

      setNotice("E-Mail wurde versendet.");
    } catch (failure: unknown) {
      setMailError(
        failure instanceof Error ? failure.message : "Die E-Mail konnte nicht versendet werden.",
      );
    } finally {
      setSending(false);
    }
  };

  const prepareOfferPdf = async (): Promise<File | null> => {
    if (busy || !offer) return null;

    setError("");
    setNotice("");

    if (!sentOffer) {
      const customerId = offer.customerId;
      if (!customerId || !Number.isSafeInteger(Number(customerId)) || Number(customerId) < 1) {
        setError("Ordne dem Angebot zuerst einen Kunden zu.");
        return null;
      }

      if (!documentParties) {
        setError("Kunden- oder Absenderdaten sind noch nicht geladen.");
        return null;
      }
    }

    setGeneratingPdf(true);
    try {
      let pdf: Blob;
      if (sentOffer) {
        pdf = await loadSentOfferPdf(businessKey, sendAttempts);
      } else if (documentParties) {
        pdf = await previewOfferDocument(
          businessKey,
          createOfferSnapshot({...offer, discount}, positions, documentParties),
        );
      } else {
        throw new Error("Kunden- oder Absenderdaten sind noch nicht geladen.");
      }
      setPdfUrl(URL.createObjectURL(pdf));

      const filename = `angebot-${businessKey.replace(/[^A-Za-z0-9_-]/g, "_")}.pdf`;
      return new File([pdf], filename, { type: "application/pdf" });
    } catch (error) {
      setError(
        error instanceof Error
          ? `PDF ${sentOffer ? "konnte nicht geladen" : "konnte nicht erstellt"} werden: ${error.message}`
          : sentOffer ? "PDF konnte nicht geladen werden." : "PDF konnte nicht erstellt werden.",
      );
      return null;
    } finally {
      setGeneratingPdf(false);
    }
  };

const createOfferInvoice = async () => {
  if (creatingInvoice || offer?.status !== "ANGENOMMEN" || !documentParties) {
    return;
  }

  setCreatingInvoice(true);
  setInvoiceFeedback("");
  let invoiceAvailable = false;

  try {
    const invoices = await getInvoices();
    const invoice =
      invoices.find((item) => item.offerBusinessKey === businessKey) ??
      (await createInvoice(businessKey));

    invoiceAvailable = true;

    navigate(`/rechnungen/${invoice.id}/bearbeiten`);
  } catch (failure: unknown) {
    if (!invoiceAvailable && failure instanceof ApiError) {
      if (failure.status === 403) {
        setInvoiceFeedback("Du darfst nur für eigene Angebote eine Rechnung erstellen.");
        return;
      }
      if (failure.status === 404) {
        setInvoiceFeedback("Das Angebot ist nicht mehr verfügbar. Bitte lade die Ansicht neu.");
        return;
      }
      if (failure.status === 409) {
        setInvoiceFeedback("Für die Rechnung muss das Angebot angenommen sein. Bitte lade die Ansicht neu.");
        return;
      }
    }
    const message = invoiceAvailable
      ? "Die Rechnung ist gespeichert. Das PDF konnte nicht geladen werden."
      : "Die Rechnung konnte nicht erstellt werden.";

    setInvoiceFeedback(
      failure instanceof Error ? `${message} ${failure.message}` : message,
    );
  } finally {
    setCreatingInvoice(false);
  }
};

const downloadPdf = async () => {
  const pdf = await prepareOfferPdf();
  if (!pdf) return;

  const url = URL.createObjectURL(pdf);
  const link = document.createElement("a");
  link.href = url;
  link.download = pdf.name;
  document.body.append(link);
  link.click();
  link.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 1000);

  setNotice("Das Angebots-PDF wurde heruntergeladen.");
};

  return (
    <div className="dashboard-page wm-dashboard wm-offer-edit-page">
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
          <h1>Angebot <span>{sentOffer ? "ansehen" : "bearbeiten"}</span></h1>
        </div>
      </header>

      {notice && notice !== "Der Angebotsentwurf wurde gespeichert." && <p className="wm-dashboard-feedback wm-dashboard-success" role="status">{notice}</p>}
      {error && <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">{error}</p>}

      {loading ? (
        <section className="wm-list-panel">
          <p className="wm-dashboard-feedback">Angebot wird geladen …</p>
        </section>
      ) : offer && (
        <>
          <section className="wm-offer-meta-card">
            <span className="wm-customer-summary-icon"><UserRound size={20} aria-hidden="true" /></span>
            <span><small>Kunde</small><strong>{documentParties?.customer.name || (offer.customerId ? "Kundendaten nicht verfügbar" : "Kein Kunde zugeordnet")}</strong></span>
            <span>
              <small>Projekt/Betreff</small>
              <input
                aria-label="Projekt/Betreff"
                maxLength={255}
                value={projectName}
                disabled={!editable}
                onChange={(event) => {
                  setProjectName(event.target.value);
                  setNotice("");
                }}
                onBlur={() => void persistProjectName()}
              />
            </span>
            <span><small>Angebotsnummer</small><strong>{offer.offerNumber || "Noch nicht vergeben"}</strong></span>
            <span>
              <small>Kundennummer</small>
              <strong>
                {documentParties?.customer.customerNumber
                  ?.replace(/^KD-(\d+)-(\d+)$/, "$1$2") || "–"}
              </strong>
            </span>
            <span><small>Datum</small><strong>{offer.createdAt ? new Date(offer.createdAt).toLocaleDateString("de-DE") : "—"}</strong></span>
            <span><small>Gültig bis</small><strong>{formatOfferValidUntil(offer.createdAt)}</strong></span>
          </section>

          <section className="wm-offer-edit-grid">
            <div className="wm-offer-lines-panel">
              <div className="wm-section-heading">
                <h2><FileText size={17} aria-hidden="true" />Positionen</h2>
              </div>
              <div className="wm-offer-table-wrap">
                <table className="wm-offer-edit-table">
                  <thead>
                    <tr>
                      <th scope="col">Pos.</th><th>Bezeichnung</th><th>Menge</th><th>Einheit</th>
                      <th>Einzelpreis (€)</th><th>Gesamt</th><th><span className="wm-sr-only">Aktionen</span></th>
                    </tr>
                  </thead>
                  <tbody>
                    {positions.map((position, index) => {
                      const lineTotal = parseAmount(position.menge) * parseAmount(position.einzelPreis);
                      return (
                        <tr key={position.key}>
                          <td data-label="Pos."><span className="wm-offer-position-index">{index + 1}</span></td>
                          <td className="wm-offer-description-cell" data-label="Bezeichnung">
                            <div
                              onBlur={(event) => {
                                if (!event.currentTarget.contains(event.relatedTarget)) {
                                  setCatalogField((current) =>
                                    current?.key === position.key ? null : current,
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
                              <input
                                aria-label="Bezeichnung"
                                autoComplete="off"
                                ref={index === positions.length - 1 ? lastPositionDescriptionRef : undefined}
                                value={position.bezeichnung}
                                disabled={!editable}
                                readOnly={catalogAdding}
                                onFocus={() => setCatalogField((current) =>
                                  current?.key === position.key
                                    ? current
                                    : { key: position.key, query: position.bezeichnung },
                                )}
                                onChange={(event) => {
                                  const query = event.target.value;
                                  updatePosition(position.key, "bezeichnung", query);
                                  setCatalogField({ key: position.key, query });
                                }}
                              />
                              {editable &&
                                catalogField?.key === position.key &&
                                catalogField.query.trim().length >= 2 && (
                                  catalogSearch?.field === catalogField ? (
                                    <>
                                      {catalogSearch.results.length > 0 && (
                                        <ul
                                          className="wm-offer-catalog-results"
                                          aria-label="Katalogvorschläge"
                                        >
                                          {catalogSearch.results.map((item) => (
                                            <li key={item.id}>
                                              <button
                                                type="button"
                                                aria-disabled={catalogAdding}
                                                onClick={() => void selectCatalogItem(position.key, item.id)}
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
                          </td>
                          <td data-label="Menge"><input aria-label="Menge" inputMode="decimal" value={position.menge} disabled={!editable} onChange={(event) => updatePosition(position.key, "menge", event.target.value)} /></td>
                          <td data-label="Einheit">
                            <ProfileSelect
                              label={`Einheit für Position ${index + 1}`}
                              value={positionUnitValue(position.einheit)}
                              onChange={(value) => updatePosition(position.key, "einheit", value)}
                              options={positionUnitOptions(position.einheit)}
                              disabled={!editable}
                            />
                          </td>
                          <td data-label="Einzelpreis (€)"><input aria-label="Nettoeinzelpreis in Euro" inputMode="decimal" value={position.einzelPreis.replace(".", ",")} disabled={!editable} onChange={(event) => updatePosition(position.key, "einzelPreis", event.target.value)} /></td>
                          <td className="wm-offer-line-total" data-label="Gesamt">
                            <span className="wm-offer-total-box">
                              <span>{money(roundMoney(lineTotal - positionDiscount(position)))}</span>
                              {position.discountRate != null && (
                                <small>
                                  −{money(positionDiscount(position))} ({position.discountRate} %)
                                </small>
                              )}
                            </span>
                          </td>
                          <td data-label="Aktionen"><button className="wm-icon-button wm-delete-position" type="button" disabled={!editable} onClick={() => requestRemovePosition(position.key)} aria-label="Position entfernen"><Trash2 size={15} /></button></td>
                        </tr>
                      );
                    })}
                    {!positions.length && <tr><td className="wm-empty-cell" colSpan={7}>{offer.status === "IN_BEARBEITUNG"
                      ? "Die Angebotspositionen werden ermittelt. Die Ansicht aktualisiert sich automatisch."
                      : offer.speechSnippet?.trim() ? "Keine Positionen erkannt. Die Spracheingabe ist gespeichert. Füge Positionen manuell hinzu."
                      : "Noch keine Positionen vorhanden. Füge eine Position hinzu."}</td></tr>}
                  </tbody>
                </table>
              </div>
              <button className="wm-add-position-link" type="button" onClick={addPosition} disabled={!editable}
                title={!editable ? "Nur Angebotsentwürfe können bearbeitet werden." : undefined}>
                <Plus size={14} aria-hidden="true" />Position hinzufügen
              </button>
              {editable && positions.length > 0 && (
                <details className="wm-offer-position-discounts">
                  <summary>
                    <span>Rabatt hinzufügen</span>
                    <ChevronDown size={16} aria-hidden="true" />
                  </summary>
                  {discount && (
                    <p>Ein Positionsrabatt ersetzt den bisherigen Kategorienrabatt.</p>
                  )}
                  <div className="wm-offer-position-discounts-scroll">
                    <table>
                      <thead>
                        <tr>
                          <th scope="col">Pos.</th>
                          <th scope="col">Bezeichnung</th>
                          <th scope="col">Rabatt (%)</th>
                        </tr>
                      </thead>
                      <tbody>
                        {positions.map((position, index) => (
                          <tr key={position.key}>
                            <td>{index + 1}</td>
                            <td>{position.bezeichnung || "Unbenannte Position"}</td>
                            <td>
                              <input
                                aria-label={`Rabatt in Prozent für Position ${index + 1}`}
                                inputMode="decimal"
                                value={pendingDiscounts[position.key]
                                  ?? String(position.discountRate ?? "").replace(".", ",")}
                                placeholder="0"
                                onChange={(event) => {
                                  const value = event.target.value;
                                  setPendingDiscounts((current) => ({ ...current, [position.key]: value }));
                                }}
                              />
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                  <div className="wm-offer-position-discount-actions">
                    <button
                      className="wm-button wm-button-primary"
                      type="button"
                      disabled={!positions.some((position) => pendingDiscounts[position.key] !== undefined)}
                      onClick={() => {
                        const updated = positions.map((position) => {
                          const value = pendingDiscounts[position.key]?.trim();
                          if (value === undefined) return position;

                          const rate = value === "" ? 0 : parseAmount(value);
                          if (value && (!/^\d{1,3}(?:[.,]\d{1,2})?$/.test(value) || rate > 100)) {
                            return null;
                          }
                          return { ...position, discountRate: rate > 0 ? rate : null };
                        });

                        if (updated.some((position) => position === null)) {
                          setError("Rabatt muss zwischen 0 und 100 % liegen und darf höchstens zwei Nachkommastellen haben.");
                          return;
                        }

                        const validPositions = updated.filter((position) => position !== null);
                        setPositions(validPositions);
                        if (validPositions.some((position) => position.discountRate != null)) {
                          setDiscount(null);
                        }
                        setPendingDiscounts({});
                        setError("");
                      }}
                    >
                      Rabatt anwenden
                    </button>
                    <button
                      className="wm-button wm-button-secondary"
                      type="button"
                      onClick={() => {
                        setPositions((current) => current.map((position) => ({
                          ...position,
                          discountRate: null,
                        })));
                        setDiscount(null);
                        setPendingDiscounts({});
                        setError("");
                      }}
                    >
                      Alle Rabatte entfernen
                    </button>
                  </div>
                </details>
              )}
            </div>

            <aside className="wm-offer-preview-panel">
              <h2>
                <FileText size={17} aria-hidden="true" />
                {sentOffer ? "Versendetes PDF" : "Angebotsvorschau"}
              </h2>
              <div className={`wm-offer-preview${pdfUrl ? " wm-offer-preview-pdf" : ""}`}>
                {pdfUrl ? (
                  <iframe
                    title="Angebotsvorschau"
                    src={`${pdfUrl}#toolbar=0&navpanes=0&scrollbar=0&view=Fit`}
                  />
                ) : (
                  <>
                    <FileText size={30} aria-hidden="true" />
                    <span>{previewLoading ? "PDF-Vorschau wird aktualisiert …" : "Die PDF-Vorschau erscheint hier."}</span>
                  </>
                )}
              </div>
              {!positions.length && <p className="wm-dashboard-feedback" role="note">Leeres PDF ist möglich; ein Versand ohne Positionen bleibt gesperrt.</p>}
              <p className="wm-preview-pagination">‹ Seite 1 von 1 ›</p>
              <div className="wm-offer-summary">
                <h3>Zusammenfassung</h3>
                <p><span>Zwischensumme</span><strong>{money(subtotal)}</strong></p>
                {deduction > 0 && (
                  <p>
                    <span>{discount ? discountLabel(discount) : "Positionsrabatt"}</span>
                    <strong>−{money(deduction)}</strong>
                  </p>
                )}

                <p><span>MwSt. (19 %)</span><strong>{money(roundMoney(total * 0.19))}</strong></p>
                <p className="wm-offer-grand-total"><span>Gesamtbetrag</span><strong>{money(roundMoney(total + roundMoney(total * 0.19)))}</strong></p>
              </div>
              <button className="wm-preview-download" type="button" onClick={() => void downloadPdf()} disabled={busy}>
                <ArrowDownToLine size={14} aria-hidden="true" />
                {generatingPdf
                  ? "PDF wird geladen …"
                  : sentOffer ? "Versendetes PDF herunterladen" : "PDF herunterladen"}
              </button>
            </aside>
          </section>

          {notice === "Der Angebotsentwurf wurde gespeichert." && <p className="wm-dashboard-feedback wm-dashboard-success" role="status" aria-live="polite">{notice}</p>}
          <div className="wm-offer-edit-actions">
            {offer.sourceOfferBusinessKey && (
              <Link
                className="wm-button wm-button-secondary wm-offer-source-link"
                to={`/angebote/${encodeURIComponent(offer.sourceOfferBusinessKey)}/bearbeiten`}
                onClick={(event) => requestNavigation(event, `/angebote/${encodeURIComponent(offer.sourceOfferBusinessKey ?? "")}/bearbeiten`)}
              >
                Ursprungsangebot öffnen
              </Link>
            )}
            <Link className="wm-button wm-button-secondary" to="/dokumente?tab=angebote" onClick={(event) => requestNavigation(event, "/dokumente?tab=angebote")}>Abbrechen</Link>
            <button className="wm-button wm-button-secondary" type="button" onClick={() => void saveDraft()} disabled={!editable}>
              {saving ? "Wird gespeichert …" : notice === "Der Angebotsentwurf wurde gespeichert." && !hasUnsavedChanges ? "Entwurf gespeichert" : "Entwurf speichern"}
            </button>

            <span
              title={sendBlockedReason}
              tabIndex={sendBlockedReason ? 0 : undefined}
              aria-label={sendBlockedReason}
              style={{ display: "inline-flex" }}
            >
              <button
                className="wm-button wm-button-primary"
                type="button"
                disabled={Boolean(sendBlockedReason) || sendInProgress || busy || positions.length === 0}
                style={
                  sendBlockedReason
                    ? { pointerEvents: "none", opacity: 0.5 }
                    : undefined
                }
                onClick={() => {
                  if (sendBlockedReason) return;

                  if (hasUnsavedChanges) {
                    setError("Bitte speichere deine Änderungen, bevor du das Angebot versendest.");
                    return;
                  }

                  setError("");
                  setMailError("");
                  setSendChannelOpen(true);
                }}
              >
                <Send size={15} aria-hidden="true" />
                {sending
                  ? "Wird versendet …"
                  : sendAttempts[0]?.result === "FAILED"
                    ? "Erneut versuchen"
                    : resendAllowed || sendAttempts.length > 0
                      ? "Erneut versenden"
                      : "Angebot versenden"}
              </button>
            </span>

            {offer.status === "ANGENOMMEN" && (
              <button
                className="wm-button wm-button-secondary"
                type="button"
                disabled={creatingInvoice || !documentParties}
                onClick={() => void createOfferInvoice()}
              >
                {creatingInvoice ? "Rechnung wird erstellt …" : "Rechnung erstellen"}
              </button>
            )}

          </div>

          {offer.status === "ANGENOMMEN" && invoiceFeedback && (
            <p className="wm-profile-hint" role="status">{invoiceFeedback}</p>
          )}

          {sending && <p role="status">Versand läuft …</p>}
          {sendInProgress && !sending && <p role="status">Versand läuft bereits …</p>}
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
          {sendHistoryError && <p className="wm-dashboard-error" role="alert">{sendHistoryError}</p>}

          {sendChannelOpen && !sendBlockedReason && (
            <DocumentSendChannelDialog
              documentLabel="Angebot"
              preparePdf={prepareOfferPdf}
              onRelease={initialSendAllowed ? releaseOfferForExternalSharing : undefined}
              senderName={documentParties?.issuer.name}
              loadCustomerLink={offer.status === "VERSENDET"
                ? async () => customerLinkWithPdf(offer, await getStoredOfferDocumentId(businessKey, sendAttempts))
                : undefined}
              onEmail={() => {
                setSendChannelOpen(false);
                setSendDialogOpen(true);
              }}
              onClose={() => setSendChannelOpen(false)}
            />
          )}
          {sendDialogOpen && !sendBlockedReason && (
            <OfferSendDialog
              customerName={documentParties?.customer.name}
              customerEmail={documentParties?.recipientEmail}
              offerNumber={offer.offerNumber}
              sending={sending}
              resend={sendAttempts.length > 0 || resendAllowed}
              error={mailError}
              blockedReason={mailBlockedReason}
              onClose={() => setSendDialogOpen(false)}
              canReplaceOriginal={Boolean(offer.sourceOfferBusinessKey) && !resendAllowed}
              onSend={(replaceOriginal) => void send(replaceOriginal)}
            />
          )}
          <p className="wm-profile-hint">Änderungen werden mit „Entwurf speichern“ dauerhaft gespeichert.</p>
        </>
      )}
    </div>
  );
}
