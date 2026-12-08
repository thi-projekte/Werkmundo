import { ApiError, authorizedFetch } from "../http/apiClient";

export type OfferPosition = {
  id?: number;
  hersteller?: string;
  bezeichnung: string;
  beschreibung?: string;
  menge: number | string;
  einheit: string;
  einzelPreis: number | string;
  positionsPreis?: number | string;
  reihenfolge?: number;
  type?: string;
};

export type OfferRecord = {
  id: number;
  businessKey: string;
  offerNumber?: string | null;
  annahmeToken?: string | null;
  customerId?: string;
  title?: string;
  sourceOfferBusinessKey?: string | null;
  replacedByBusinessKey?: string | null;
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
  bezeichnung: string;
  menge: number;
  einheit: string;
  einzelPreis: number;
};

export async function updateDraftPositions(
  businessKey: string,
  positions: DraftPositionInput[],
): Promise<OfferRecord> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/draft-positions`,
    {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ positions }),
    },
  );

  if (!response.ok) {
    throw new Error(
      `Angebotspositionen konnten nicht gespeichert werden (HTTP ${response.status})`,
    );
  }

  return (await response.json()) as OfferRecord;
}

export async function confirmOfferMailDispatch(
  businessKey: string,
  contact: { companyEmail?: string; companyPhoneNumber?: string },
  replaceSourceOffer = false,
): Promise<void> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/mail-dispatch-confirmation`,
    {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ ...contact, replaceSourceOffer }),
    },
  );

  if (!response.ok) {
    if (response.status === 409 && replaceSourceOffer) {
      const error = await response.json() as { code?: string; message?: string };
      if (error.code === "SOURCE_OFFER_NOT_OPEN") {
        throw new ApiError(
          error.message || "Das Ursprungsangebot war nicht mehr offen und wurde nicht ersetzt.",
          response.status,
          error.code,
        );
      }
    }
    throw new ApiError(
      `Versandstatus konnte nicht gespeichert werden (HTTP ${response.status}).`,
      response.status,
    );
  }
}

export async function reserveOfferMailDispatchNumber(
  businessKey: string,
): Promise<{ offerNumber: string; annahmeToken: string }> {
  const response = await authorizedFetch(
    `${offerServiceUrl}/offers/${encodeURIComponent(businessKey)}/mail-dispatch-number`,
    { method: "POST" },
  );

  if (!response.ok) {
    throw new Error(`Angebotsnummer konnte nicht vergeben werden (HTTP ${response.status}).`);
  }

  return response.json();
}