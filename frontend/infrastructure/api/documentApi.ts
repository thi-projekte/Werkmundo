import { authorizedFetch, authorizedJson, ApiError } from "../http/apiClient";
import type { OfferRecord } from "./offerApi";

export type InvoiceRecord = {
  id: number;
  rechnungsnummer: string | null;
  sentAt?: string | null;
  offerBusinessKey: string;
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
  };
};

export type InvoicePositionRecord = {
  bezeichnung: string;
  menge: number | string;
  einheit?: string;
  einzelPreis: number | string;
  positionsPreis: number | string;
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
};

export type OfferDocumentSnapshot = {
  documentDate: string;
  referenceNumber: string;
  issuer: InvoiceIssuer;
  customer: InvoiceIssuer;
  items: {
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
  result: "IN_PROGRESS" | "SENT" | "FAILED";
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
  "id" | "bezeichnung" | "menge" | "einheit" | "einzelPreis"
>;

export function saveInvoicePositions(id: number, positions: InvoicePositionInput[]) {
  return authorizedJson<InvoiceRecord>(`${offerServiceUrl}/rechnungen/${id}/positions`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ positions }),
  });
}

export function prepareInvoiceSending(id: number, positions: InvoicePositionInput[]) {
  return authorizedJson<InvoiceRecord>(`${offerServiceUrl}/rechnungen/${id}/prepare-send`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ positions }),
  });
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

export function getOfferDocumentMetadata(businessKey: string): Promise<DocumentMetadata> {
  return authorizedJson<DocumentMetadata>(
    `${documentServiceUrl}/documents/offers/${encodeURIComponent(businessKey)}`,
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
