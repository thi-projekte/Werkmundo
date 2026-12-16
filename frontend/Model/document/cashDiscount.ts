import {roundMoney} from "./discount";
export type CashDiscount = {rate: number; days: number};

export function cashDiscountSummary(gross: number, cash: CashDiscount | null | undefined, invoiceDate?: string) {
  if (!cash || !Number.isFinite(cash.rate) || cash.rate <= 0 || cash.rate > 100 || !Number.isInteger(cash.days) || cash.days < 1
      || !invoiceDate || !/^\d{4}-\d{2}-\d{2}$/.test(invoiceDate)) return null;
  const date = new Date(`${invoiceDate}T00:00:00Z`);
  if (!Number.isFinite(date.getTime()) || date.toISOString().slice(0,10) !== invoiceDate) return null;
  date.setUTCDate(date.getUTCDate() + cash.days);
  if (!Number.isFinite(date.getTime()) || date.getUTCFullYear() > 9999) return null;
  const deadline = date.toLocaleDateString("de-DE", {timeZone:"UTC"});
  const amount = roundMoney(gross * cash.rate / 100);
  return {deadline, amount, payable: roundMoney(gross - amount)};
}
