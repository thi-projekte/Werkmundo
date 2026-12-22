export const companyLegalForms: [string, string][] = [["", "Bitte auswählen"], ["Einzelunternehmen", "Einzelunternehmen"], ["GbR", "GbR"], ["GmbH", "GmbH"], ["UG", "UG"], ["Sonstige", "Sonstige"]];
export const companyTrades: [string, string][] = [["", "Bitte auswählen"], ["Elektro", "Elektro"], ["Sanitär & Heizung", "Sanitär & Heizung"], ["Schreinerei", "Schreinerei"], ["Maler", "Maler"], ["Sonstiges", "Sonstiges"]];

// Retain existing profile values even if they precede the current list of choices.
export function withExistingCompanyOption(options: [string, string][], value: string): [string, string][] {
  return value && !options.some(([key]) => key === value) ? [...options, [value, value]] : options;
}

export type Employee = {
  group: string;
  hourlyRate: string;
};

/** "115,00" oder "115.5" → 115 bzw. 115.5; leer oder ungültig → null. */
export function parseHourlyRate(value: string): number | null {
  const trimmed = value.trim().replace(/\s|€/g, "");
  if (!trimmed) return null;
  const normalized = trimmed.includes(",")
    ? trimmed.replace(/\./g, "").replace(",", ".")
    : trimmed;
  const rate = Number(normalized);
  return Number.isFinite(rate) && rate >= 0 ? rate : null;
}

/** 115 → "115,00" (Anzeige wie im Eingabefeld). */
export function formatHourlyRate(rate: number): string {
  return rate.toFixed(2).replace(".", ",");
}

export type CompanySetupForm = {
  companyName: string;
  legalForm: string;
  trade: string;
  email: string;
  contact: string;
  phone: string;
  street: string;
  postalCode: string;
  city: string;
  country: string;
  employees: Employee[];
};

export type InvoiceSetupForm = {
  vatTreatment: string;
  taxNumber: string;
  taxId: string;
  invoicePrefix: string;
  paymentTerm: string;
  invoiceEmail: string;
  accountHolder: string;
  iban: string;
};

export function formatStreetAddress(street?: string | null, houseNumber?: string | null): string {
  const streetValue = street?.trim() ?? "";
  const houseNumberValue = houseNumber?.trim() ?? "";
  if (!streetValue || !houseNumberValue || streetValue.endsWith(houseNumberValue)) {
    return streetValue || houseNumberValue;
  }
  return `${streetValue} ${houseNumberValue}`;
}

export function splitStreetAddress(value: string): { street: string; houseNumber: string } {
  const normalized = value.trim();
  const match = normalized.match(/^(.+?)\s+(\d+[a-zA-Z]?(?:[-/]\d+[a-zA-Z]?)?)$/);
  return match
    ? { street: match[1].trim(), houseNumber: match[2].trim() }
    : { street: normalized, houseNumber: "" };
}

export const COMPANY_SETUP_STORAGE_KEY = "werkmundo-company-setup";
export const INVOICE_SETUP_STORAGE_KEY = "werkmundo-invoice-setup";

export const initialCompanySetup: CompanySetupForm = {
  companyName: "",
  legalForm: "",
  trade: "",
  email: "",
  contact: "",
  phone: "",
  street: "",
  postalCode: "",
  city: "",
  country: "",
  // Leere Zeilen: Beispielwerte erscheinen nur als Platzhalter (siehe EMPLOYEE_PLACEHOLDERS),
  // damit neue Konten nicht ungewollt mit Demo-Stundensaetzen gespeichert werden.
  employees: [
    { group: "", hourlyRate: "" },
    { group: "", hourlyRate: "" },
  ],
};

/** Beispielwerte je Zeile, nur als Platzhalter angezeigt. */
export const EMPLOYEE_PLACEHOLDERS: { group: string; hourlyRate: string }[] = [
  { group: "z. B. Geselle", hourlyRate: "z. B. 75,00" },
  { group: "z. B. Meister", hourlyRate: "z. B. 115,00" },
];

export function employeePlaceholder(index: number): { group: string; hourlyRate: string } {
  return EMPLOYEE_PLACEHOLDERS[index] ?? { group: "Bitte auswählen", hourlyRate: "z. B. 75,00" };
}

export const initialInvoiceSetup: InvoiceSetupForm = {
  vatTreatment: "",
  taxNumber: "",
  taxId: "",
  invoicePrefix: "",
  paymentTerm: "",
  invoiceEmail: "",
  accountHolder: "",
  iban: "",
};
