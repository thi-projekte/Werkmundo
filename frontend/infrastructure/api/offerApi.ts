import type { Discount } from "../../Model/document/discount";
import { authorizedFetch } from "../http/apiClient";

export type OfferPosition = {
  id?: number;
  discountRate?: number | null;
  hersteller?: string;
  bezeichnung: string;
  beschreibung?: string;
  menge: number | string;
  einheit: string;
  einzelPreis: number | string;
  positionsPreis?: number | string;
  katalogProduktId?: string;
  reihenfolge?: number;
  type?: string;
};

export type OfferRecord = {
  id: number;
  businessKey: string;
  offerNumber?: string | null;
  annahmeToken?: string | null;
  snapshotReference?: string | null;
  customerId?: string;
  title?: string;
  sourceOfferBusinessKey?: string | null;
  replacedByOfferBusinessKey?: string | null;
  status: string;
    statusHistory?: {
    id?: number;
    status: string;
    zeitpunkt?: string;
    notiz?: string | null;
  }[] | null;
  speechSnippet?: string;
  positions?: OfferPosition[];
  createdAt?: string;
  updatedAt?: string;
  gesamtPreis?: number | string;
  discount?: Discount | null;
  discountAmount?: number;
};

export type CreateOfferInput = {
  customerId: string;
  speechSnippet: string;
  title?: string;
};

export type SaveOfferDraftInput = {
  title: string;
  speechSnippet: string;
};

const offerServiceUrl =
  import.meta.env.VITE_OFFER_SERVICE_URL || "http://localhost:8082";

async function postJson<T>(path: string, body: unknown): Promise<T> {
  const response = await authorizedFetch(`${offerServiceUrl}${path}`, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });

  if (!response.ok) {
    throw new Error(`HTTP ${response.status}`);
  }

  return (await response.json()) as T;
}

export function createOffer(input: CreateOfferInput): Promise<OfferRecord> {
  return postJson<OfferRecord>("/offers", input);
}

export function saveOfferDraft(input: SaveOfferDraftInput): Promise<OfferRecord> {
  return postJson<OfferRecord>("/offers/drafts", input);
}

export async function deleteOffer(businessKey: string): Promise<void> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/api/offers/${encodeURIComponent(businessKey)}`,
    { method: "DELETE" },
  );

  if (!response.ok) {
    throw new Error(`Angebot konnte nicht gelöscht werden (HTTP ${response.status}).`);
  }
}

export async function duplicateOffer(businessKey: string): Promise<OfferRecord> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/duplicate`,
    { method: "POST" },
  );

  if (!response.ok) {
    throw new Error(`Angebot konnte nicht dupliziert werden (HTTP ${response.status}).`);
  }

  return (await response.json()) as OfferRecord;
}

export async function getOffers(): Promise<OfferRecord[]> {
  const response = await authorizedFetch(`${offerServiceUrl}/offers`);

  if (!response.ok) {
    throw new Error(`HTTP ${response.status}`);
  }

  return (await response.json()) as OfferRecord[];
}

export async function getOffer(businessKey: string): Promise<OfferRecord> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}`,
  );

  if (!response.ok) {
    throw new Error(`HTTP ${response.status}`);
  }

  return (await response.json()) as OfferRecord;
}

export async function updateOfferDecision(
  businessKey: string,
  status: "ANGENOMMEN" | "ABGELEHNT",
): Promise<void> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/status`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ status }),
    },
  );

  if (!response.ok) {
    throw new Error(
      `Status konnte nicht gespeichert werden (HTTP ${response.status}).`,
    );
  }
}

export async function assignOfferCustomer(
  businessKey: string,
  customerId: number,
): Promise<OfferRecord> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/customer`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ customerId }),
    },
  );

  if (!response.ok) {
    throw new Error(
      `Kundenzuordnung fehlgeschlagen (HTTP ${response.status})`,
    );
  }

  return (await response.json()) as OfferRecord;
}

export type DraftPositionInput = {
  id?: number;
  discountRate?: number | null;
  type?: string;
  bezeichnung: string;
  menge: number;
  einheit: string;
  einzelPreis: number;
};

export async function updateDraftPositions(
  businessKey: string,
  positions: DraftPositionInput[],
  discount?: Discount | null,
): Promise<OfferRecord> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/draft-positions`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ positions, discount: discount ?? null }),
    },
  );

  if (!response.ok) {
    throw new Error(
      `Angebotspositionen konnten nicht gespeichert werden (HTTP ${response.status})`,
    );
  }

  return (await response.json()) as OfferRecord;
}

export async function updateOfferTitle(
  businessKey: string,
  title: string,
): Promise<OfferRecord> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/title`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ title }),
    },
  );

  if (!response.ok) {
    throw new Error(`Projekt/Betreff konnte nicht gespeichert werden (HTTP ${response.status}).`);
  }

  return (await response.json()) as OfferRecord;
}

export async function confirmOfferMailDispatch(
  businessKey: string,
  contact: {
    companyEmail?: string;
    companyPhoneNumber?: string;
    snapshotReference: string;
    replaceOriginal?: boolean;
    externalShare?: boolean;
  },
): Promise<void> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/mail-dispatch-confirmation`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(contact),
    },
  );

  if (!response.ok) {
    const body = await response.json().catch(() => null);
    throw new Error(
      typeof body?.message === "string"
        ? body.message
        : `Versandstatus konnte nicht gespeichert werden (HTTP ${response.status}).`,
    );
  }
}

export async function reserveOfferMailDispatchNumber(
  businessKey: string,
  replaceOriginal = false,
): Promise<{
  offerNumber: string;
  annahmeToken: string;
  snapshot: {
    reference: string;
    discount?: Discount | null;
    customerId: string;
    kundendaten: {
      vorname?: string; nachname?: string; email?: string; strasse?: string;
      hausnummer?: string; plz?: string; ort?: string; kundennummer?: string;
    };
    positions: OfferPosition[];
  };
}> {

  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/mail-dispatch-number${replaceOriginal ? "?replaceOriginal=true" : ""}`,
    { method: "POST" },
  );

  if (response.status === 409 && replaceOriginal) {
    throw new Error(
      "Die Ersetzung konnte nicht vorbereitet werden. Prüfe den Status des Ursprungsangebots.",
    );
  }
  if (!response.ok) {
    throw new Error(`Versandvorbereitung fehlgeschlagen (HTTP ${response.status}).`);
  }

  return response.json();
}