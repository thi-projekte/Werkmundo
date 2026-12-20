import type { InvoiceRecord, InvoiceIssuer } from "../../infrastructure/api/documentApi";

/** Numeric inputs are strings while editing; the PDF service requires JSON numbers. */
export function invoicePreviewPayload(invoice: InvoiceRecord, issuer: InvoiceIssuer) {
  function amount(value: number | string | null, label: string): number {
    const normalized = typeof value === "string" ? value.trim().replace(",", ".") : value;
    if (normalized === null || normalized === "" || !Number.isFinite(Number(normalized))) {
      throw new Error(`Bitte prüfe ${label} für die PDF-Vorschau.`);
    }
    return Number(normalized);
  }
  return {
    rechnungsentwurf: {
      ...invoice,
      rechnungsnummer: invoice.rechnungsnummer || "ENTWURF",
      issuer,
      gesamtPreis: amount(invoice.gesamtPreis, "den Gesamtpreis"),
      positions: invoice.positions.map((position, index) => {
        if (!position.bezeichnung?.trim()) {
          throw new Error(`Bitte ergänze die Bezeichnung in Position ${index + 1}.`);
        }
        const label = `Menge und Preis in Position ${index + 1}`;
        return {
          ...position,
          menge: amount(position.menge, label),
          einzelPreis: amount(position.einzelPreis, label),
          positionsPreis: amount(position.positionsPreis, label),
        };
      }),
    },
  };
}
