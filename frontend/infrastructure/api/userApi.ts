import { ApiError, authorizedFetch, authorizedJson } from "../http/apiClient";
import {
  formatHourlyRate,
  parseHourlyRate,
  type Employee,
} from "../../Model/onboarding/setupForms";

export type CustomerProfile = {
  id: number;
  customerNumber?: string;
  email: string;
  firstName?: string;
  lastName?: string;
  phoneNumber?: string;
  companyName?: string;
  legalForm?: string;
  vatId?: string;
  tradeRegisterNumber?: string;
  street?: string;
  houseNumber?: string;
  zipCode?: string;
  city?: string;
  state?: string;
  country?: string;
};

export type CustomerInput = Omit<CustomerProfile, "id" | "customerNumber">;

export type UserProfile = {
  taxNumber?: string;
  vatId?: string;
  vatTreatment?: string;
  taxIdType?: string;
  invoicePrefix?: string;
  invoiceEmail?: string;
  paymentTerms?: string;
  id: number;
  email: string;
  firstName?: string;
  lastName?: string;
  companyName?: string;
  legalForm?: string;
  industry?: string;
  street?: string;
  houseNumber?: string;
  zipCode?: string;
  city?: string;
  country?: string;
  companyEmail?: string;
  companyPhoneNumber?: string;
  accountHolder?: string;
  iban?: string;
  roles?: string[];
  profilePictureUrl?: string;
};

export type CompanyDataUpdate = Partial<Pick<UserProfile,
  | "companyName"
  | "legalForm"
  | "industry"
  | "companyEmail"
  | "companyPhoneNumber"
  | "street"
  | "houseNumber"
  | "zipCode"
  | "city"
  | "country"
  | "vatId"
  | "taxNumber"
  | "vatTreatment"
  | "taxIdType"
  | "invoicePrefix"
  | "invoiceEmail"
  | "paymentTerms"
  | "accountHolder"
  | "iban"
>>;

// Basis inkl. /api/users (siehe .env.example und Dockerfile.frontend)
const userServiceUrl =
  import.meta.env.VITE_USER_SERVICE_URL || "http://localhost:8081/api/users";
const customersUrl = `${userServiceUrl}/customers`;

export function getCurrentUser(): Promise<UserProfile> {
  return authorizedJson<UserProfile>(`${userServiceUrl}/me`);
}

async function throwApiResponseError(response: Response): Promise<never> {
  const body = (await response.text()).trim();
  let message = `HTTP ${response.status}`;
  if (body && !/<(?:!doctype|html|head|body|center)\b/i.test(body)) {
    try {
      const payload: unknown = JSON.parse(body);
      if (typeof payload === "string") {
        message = payload.slice(0, 180);
      } else if (payload && typeof payload === "object" && "message" in payload && typeof payload.message === "string") {
        message = payload.message.slice(0, 180);
      } else if (!body.startsWith("{") && !body.startsWith("[")) {
        message = body.slice(0, 180);
      }
    } catch {
      message = body.slice(0, 180);
    }
  }
  throw new ApiError(message, response.status);
}

export async function saveCompanyData(data: CompanyDataUpdate): Promise<void> {
  const response = await authorizedFetch(`${userServiceUrl}/company`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(data),
  });
  if (!response.ok) {
    throw new ApiError(`HTTP ${response.status}`, response.status);
  }
}

export async function uploadProfilePicture(file: File): Promise<string> {
  const body = new FormData();
  body.append("file", file);
  const response = await authorizedFetch(`${userServiceUrl}/profile-picture`, {
    method: "POST",
    body,
  });
  if (!response.ok) {
    const messages: Record<number, string> = {
      400: "Der Server hat das Bild abgelehnt (HTTP 400).",
      401: "Deine Sitzung ist abgelaufen. Bitte erneut anmelden (HTTP 401).",
      403: "Der Upload wurde vom Server verweigert (HTTP 403).",
      404: "Die Upload-Schnittstelle ist nicht erreichbar (HTTP 404).",
      413: "Der Server lehnt die Upload-Größe ab (HTTP 413).",
      415: "Der Server akzeptiert das Bildformat nicht (HTTP 415).",
      500: "Der Server konnte das Bild nicht speichern (HTTP 500).",
    };
    throw new Error(messages[response.status] ?? `Profilbild konnte nicht gespeichert werden (HTTP ${response.status}).`);
  }
  const result = (await response.json()) as { url: string };
  return result.url;
}

export async function getProfilePicturePreview(path: string): Promise<string> {
  const base = new URL(userServiceUrl, window.location.origin);
  // The server returns /api/users/...; preserve /svc/user when behind the gateway.
  const prefix = base.pathname.replace(/\/api\/users\/?$/, "");
  const url = path.startsWith("/api/users/") ? new URL(prefix + path, base.origin) : new URL(path, base);
  if (url.origin !== base.origin) throw new Error("Ungültige Profilbild-Adresse");
  const response = await authorizedFetch(url.toString(), { headers: { Accept: "image/*" } });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return URL.createObjectURL(await response.blob());
}

type LaborRatesResponse = {
  verrechnungssaetze: { gruppe: string; stundensatz: number }[];
};

/**
 * Verrechnungssätze je Mitarbeitergruppe aus dem Profil (Datenbank).
 * Die KI-Angebotserstellung bepreist damit z. B. "7 Meisterstunden".
 */
/**
 * Speichert den im Onboarding/Profil angegebenen Ansprechpartner ("Vorname Nachname") als
 * Namen des Nutzers. Das Dashboard begrüßt damit, unabhängig vom Namen in Keycloak.
 */
export async function saveContactName(contact: string): Promise<void> {
  const [firstName = "", ...rest] = contact.trim().split(/\s+/).filter(Boolean);
  if (!firstName) return;
  await authorizedJson<UserProfile>(`${userServiceUrl}/profile`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ firstName, lastName: rest.join(" ") }),
  });
}

export async function getLaborRates(): Promise<Employee[]> {
  const response = await authorizedFetch(`${userServiceUrl}/profile/labor-rates`);
  if (!response.ok) await throwApiResponseError(response);
  const data = (await response.json()) as LaborRatesResponse;
  return (data.verrechnungssaetze ?? []).map((satz) => ({
    group: satz.gruppe,
    hourlyRate: formatHourlyRate(satz.stundensatz),
  }));
}

export async function saveLaborRates(employees: Employee[]): Promise<void> {
  const verrechnungssaetze = employees
    .filter((employee) => employee.group.trim() !== "")
    .map((employee) => {
      const stundensatz = parseHourlyRate(employee.hourlyRate);
      if (stundensatz === null) {
        throw new Error(`Bitte einen gültigen Verrechnungssatz für ${employee.group} eintragen.`);
      }
      return { gruppe: employee.group.trim(), stundensatz };
    });
  const response = await authorizedFetch(`${userServiceUrl}/profile/labor-rates`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ verrechnungssaetze }),
  });
  if (!response.ok) await throwApiResponseError(response);
}

export function getCustomers(): Promise<CustomerProfile[]> {
  return authorizedJson<CustomerProfile[]>(customersUrl);
}

export function getCustomer(id: number): Promise<CustomerProfile> {
  return authorizedJson<CustomerProfile>(`${customersUrl}/${id}`);
}

export function createCustomer(customer: CustomerInput): Promise<CustomerProfile> {
  return authorizedJson<CustomerProfile>(customersUrl, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(customer),
  });
}

export function updateCustomer(
  id: number,
  customer: Partial<CustomerInput>,
): Promise<CustomerProfile> {
  return authorizedJson<CustomerProfile>(`${customersUrl}/${id}`, {
    method: "PUT",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(customer),
  });
}

export async function deleteCustomer(id: number): Promise<void> {
  await authorizedJson<void>(`${customersUrl}/${id}`, { method: "DELETE" });
}
