import { authorizedFetch } from "../http/apiClient";

async function request<T>(path: string, init?: RequestInit): Promise<T> {
  const response = await authorizedFetch(`/svc/catalog/catalog/material${path}`, init);
  if (!response.ok) {
    const body: unknown = await response.json().catch(() => null);
    const message = body && typeof body === "object" && "message" in body && typeof body.message === "string"
      ? body.message
      : response.status === 413 ? "Die Datei ist zu groß. Bitte wähle eine CSV-Datei unter 10 MB."
      : `Kataloganfrage fehlgeschlagen (HTTP ${response.status}).`;
    throw new Error(message);
  }
  return response.json() as Promise<T>;
}

export type CatalogPriceBasis = 'NET' | 'GROSS';

export function getCatalogStatus() {
  return request<{ articleCount: number; standardCatalog: boolean }>("/status");
}
export function uploadCatalog(file: File, priceBasis: CatalogPriceBasis, taxRate: string) {
  const body = new FormData();
  body.append("file", file);
  body.append("priceBasis", priceBasis);
  if (priceBasis === 'GROSS') body.append("taxRate", taxRate.trim());
  return request<number>("/import/csv", { method: "POST", body });
}
export interface CatalogSearchItem {
  id: string;
  articleNumber: string;
  name: string;
  manufacturer: string;
  description: string;
  category: string;
  unit: string;
}

export interface CatalogItemDetails extends CatalogSearchItem {
  price: number;
  currency: string;
  priceBasis: CatalogPriceBasis | null;
  taxRate: number | null;
}

export async function searchCatalogItems(query: string): Promise<CatalogSearchItem[]> {
  const term = query.trim();
  if (!term) return [];

  const params = new URLSearchParams({ q: term, limit: "15" });
  const result = await request<{ candidates: CatalogSearchItem[] }>(`/search?${params}`);
  return result.candidates;
}

export function getCatalogItem(id: string): Promise<CatalogItemDetails> {
  return request<CatalogItemDetails>(`/${encodeURIComponent(id)}`);
}