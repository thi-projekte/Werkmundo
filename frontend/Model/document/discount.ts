export type PositionType = "MATERIAL" | "ARBEITSZEIT" | "ANFAHRT" | "OTHER";
export type Discount = { rate: number; target: "MATERIAL" | "ARBEITSZEIT" };
export const discountLabel = (d: Discount) => `Rabatt ${d.rate} % auf ${d.target === "MATERIAL" ? "Material" : "Arbeitszeit"}`;
export const roundMoney = (value: number) => Math.round((value + Number.EPSILON) * 100) / 100;
export function discountAmount(discount: Discount | null | undefined, positions: {type?: string; positionsPreis?: number | string | null}[]) {
  if (!discount) return 0;
  const base = positions.filter(p => p.type === discount.target).reduce((sum, p) => sum + Number(p.positionsPreis ?? 0), 0);
  return roundMoney(base * discount.rate / 100);
}
