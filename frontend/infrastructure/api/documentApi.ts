import type {CashDiscount} from "../../Model/document/cashDiscount";
import type { Discount } from "../../Model/document/discount";
import { authorizedFetch, authorizedJson, ApiError } from "../http/apiClient";
import type { OfferRecord } from "./offerApi";

export type InvoiceRecord = {
  cashDiscount?: CashDiscount | null;
  cashDiscountDeadline?: string | null;
  cashDiscountAmount?: number | null;
  cashDiscountPayable?: number | null;
  discount?: Discount | null;
  discountAmount?: number;
  details?: InvoiceDetails | null;
  id: number;
  rechnungsnummer: string | null;
  sentAt?: string | null;
  offerBusinessKey: string;
  projectName?: string | null;
  gesamtPreis: number | string;
  createdAt: string;
  positions: InvoicePositionRecord[];
  kundendaten?: {
    vorname?: string;
    nachname?: string;
    email?: string;
    strasse?: string;
    hausnummer?: string;
    plz?: string;
    ort?: string;
    kundennummer?: string;
  };
};

export type InvoiceDetails = {
  invoiceDate: string; serviceDate: string;
  name: string; street: string; houseNumber: string; zipCode: string; city: string;
  email: string; taxNumber: string; vatId: string;
};

export class InvoiceValidationError extends Error {
  constructor(message: string, public fieldErrors: Record<string, string>, public invoice?: InvoiceRecord) {
    super(message);
  }
}

export type InvoicePositionRecord = {
  discountRate?: number | null;
  type?: string;
  bezeichnung: string | null;
  menge: number | string | null;
  einheit?: string;
  einzelPreis: number | string | null;
  positionsPreis: number | string | null;
  id?: number;
};

export type DocumentMetadata = {
  documentId: string;
  documentType?: string;
  fileName?: string;
};

export type InvoiceIssuer = {
  name: string;
  address: string;
  email: string;
  customerNumber?: string;
};

export type OfferDocumentSnapshot = {
  discount?: Discount | null;
  documentDate: string;
  referenceNumber: string;
  projectName?: string;
  issuer: InvoiceIssuer;
  customer: InvoiceIssuer;
  items: {
    type?: string;
    discountRate?: number | null;
    description: string;
    quantity: number;
    unit: string;
    unitPrice: number;
    lineTotal: number;
  }[];
  netAmount: number;
  taxLines: { label: string; rate: number; amount: number }[];
  totalAmount: number;
  currency: string;
  notes?: string;
};

export type CreatedDocument = {
  documentId: string;
};

export type DocumentSendAttempt = {
  attemptId: string;
  documentId: string;
  recipientEmail: string;
  attemptedAt: string;
  completedAt?: string | null;
  result: "IN_PROGRESS" | "SENT" | "FAILED" | "UNKNOWN";
  errorMessage?: string | null;
};

export type SendAttemptOptions = {
  attemptId: string;
  resend: boolean;
};

const offerServiceUrl =
  import.meta.env.VITE_OFFER_SERVICE_URL || "http://localhost:8082";
const documentServiceUrl =
  import.meta.env.VITE_INVOICE_SERVICE_URL || import.meta.env.VITE_DOCUMENT_SERVICE_URL || "http://localhost:8084";

export function listDocuments(): Promise<DocumentMetadata[]> {
  return authorizedJson<DocumentMetadata[]>(`${documentServiceUrl}/documents`);
}

export async function grantOfferPdfAccess(documentId: string): Promise<string> {
  const { accessKey } = await authorizedJson<{ accessKey: string }>(
    `${documentServiceUrl}/documents/offers/${encodeURIComponent(documentId)}/pdf-access`,
    { method: "POST" },
  );
  return accessKey;
}

export function getOfferDocumentMetadata(businessKey: string): Promise<DocumentMetadata> {
  return authorizedJson<DocumentMetadata>(
    `${documentServiceUrl}/documents/offers/${encodeURIComponent(businessKey)}`,
  );
}

export function getDocumentOffers(): Promise<OfferRecord[]> {
  return authorizedJson<OfferRecord[]>(`${offerServiceUrl}/offers`);
}

export function getInvoices(): Promise<InvoiceRecord[]> {
  return authorizedJson<InvoiceRecord[]>(`${offerServiceUrl}/rechnungen`);
}

export function getInvoice(invoiceId: string): Promise<InvoiceRecord> {
  return authorizedJson<InvoiceRecord>(
    `${offerServiceUrl}/rechnungen/${encodeURIComponent(invoiceId)}`,
  );
}

export type InvoicePositionInput = Pick<
  InvoicePositionRecord,
  "id" | "bezeichnung" | "menge" | "einheit" | "einzelPreis" | "type"
>;

async function updateInvoice(id: number, action: "positions" | "prepare-send", invoice: InvoiceRecord) {
  const response = await authorizedFetch(`${offerServiceUrl}/rechnungen/${id}/${action}`, {
    method: action === "positions" ? "PUT" : "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      positions: invoice.positions,
      details: invoice.details,
      kundendaten: invoice.kundendaten,
      projectName: invoice.projectName,
      discount: invoice.discount ?? null,
      cashDiscount: invoice.cashDiscount ?? null,
    }),
  });
  if (!response.ok) {
    const body = await response.json().catch(() => null);
    if (response.status === 422 && body?.fieldErrors) {
      throw new InvoiceValidationError(body.message, body.fieldErrors, body.invoice);
    }
    throw new ApiError(`Rechnung konnte nicht verarbeitet werden (HTTP ${response.status}).`, response.status);
  }
  return response.json() as Promise<InvoiceRecord>;
}

export function saveInvoicePositions(id: number, invoice: InvoiceRecord) {
  return updateInvoice(id, "positions", invoice);
}

export function updateInvoiceProjectName(id: number, projectName: string): Promise<InvoiceRecord> {
  return authorizedJson<InvoiceRecord>(`${offerServiceUrl}/rechnungen/${id}/project-name`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ projectName }),
  });
}

export function prepareInvoiceSending(id: number, invoice: InvoiceRecord) {
  return updateInvoice(id, "prepare-send", invoice);
}

export function markInvoiceSent(id: number) {
  return authorizedJson<InvoiceRecord>(`${offerServiceUrl}/rechnungen/${id}/mark-sent`, {
    method: "POST",
  });
}

export function getDocumentSendAttempts(
  type: "OFFER" | "INVOICE",
  reference: string,
): Promise<DocumentSendAttempt[]> {
  return authorizedJson<DocumentSendAttempt[]>(
    `${documentServiceUrl}/documents/${type === "OFFER" ? "offers" : "invoices"}/${encodeURIComponent(reference)}/send-attempts`,
  );
}

export function shareInvoice(
  reference: string,
  options: SendAttemptOptions,
): Promise<DocumentSendAttempt> {
  return authorizedJson<DocumentSendAttempt>(
    `${documentServiceUrl}/documents/invoices/${encodeURIComponent(reference)}/share`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(options),
    },
  );
}

export function createInvoice(businessKey: string): Promise<InvoiceRecord> {
  return authorizedJson<InvoiceRecord>(`${offerServiceUrl}/rechnungen`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ businessKey }),
  });
}

export function generateInvoiceDocument(
  businessKey: string,
  invoice: InvoiceRecord,
  issuer: InvoiceIssuer,
): Promise<CreatedDocument> {
  return authorizedJson<CreatedDocument>(
    `${documentServiceUrl}/documents/invoices/${encodeURIComponent(businessKey)}/generate`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ rechnungsentwurf: { ...invoice, issuer } }),
    },
  );
}

export async function previewInvoiceDocument(
  invoice: InvoiceRecord,
  issuer: InvoiceIssuer,
): Promise<Blob> {
  const response = await authorizedFetch(
    `${documentServiceUrl}/documents/invoices/${encodeURIComponent(invoice.offerBusinessKey)}/preview`,
    {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        Accept: "application/pdf",
      },
      body: JSON.stringify({
        rechnungsentwurf: {
          ...invoice,
          rechnungsnummer: invoice.rechnungsnummer || "ENTWURF",
          issuer,
        },
      }),
    },
  );

  if (!response.ok) {
    throw new ApiError(`PDF-Vorschau fehlgeschlagen (HTTP ${response.status}).`, response.status);
  }

  return response.blob();
}

export function generateOfferDocument(
  businessKey: string,
  snapshot: OfferDocumentSnapshot,
  customerId: string,
  recipientEmail: string,
): Promise<CreatedDocument> {
  return authorizedJson<CreatedDocument>(
    `${documentServiceUrl}/documents/offers/${encodeURIComponent(businessKey)}/generate`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ snapshot, customerId, recipientEmail }),
    },
  );
}

export async function previewOfferDocument(
  businessKey: string,
  snapshot: OfferDocumentSnapshot,
): Promise<Blob> {
  const response = await authorizedFetch(
    `${documentServiceUrl}/documents/offers/${encodeURIComponent(businessKey)}/preview`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "application/pdf" },
      body: JSON.stringify({ snapshot }),
    },
  );
  if (!response.ok) {
    throw new ApiError(`HTTP ${response.status}`, response.status);
  }
  return response.blob();
}

export async function fetchDocumentPdf(documentId: string): Promise<Blob> {
  const response = await authorizedFetch(
    `${documentServiceUrl}/documents/${encodeURIComponent(documentId)}/pdf?inline=true`,
    { headers: { Accept: "application/pdf" } },
  );
  if (!response.ok) {
    throw new ApiError(`HTTP ${response.status}`, response.status);
  }
  return response.blob();
}

export async function shareOffer(
  businessKey: string,
  accessLink: string,
  documentId: string,
  options: SendAttemptOptions,
): Promise<DocumentSendAttempt> {
  return authorizedJson<DocumentSendAttempt>(
    `${documentServiceUrl}/documents/offers/${encodeURIComponent(businessKey)}/share`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ accessLink, documentId, ...options }),
    },
  );
}
