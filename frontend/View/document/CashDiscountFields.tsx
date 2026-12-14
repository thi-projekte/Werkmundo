import type {CashDiscount} from "../../Model/document/cashDiscount";

export function CashDiscountFields({value, disabled, onChange}: {
  value: CashDiscount | null | undefined; disabled: boolean; onChange: (value: CashDiscount | null) => void;
}) {
  return <section className="wm-profile-section wm-discount-fields" aria-label="Skonto">
    {!value ? <button type="button" className="wm-button wm-button-secondary" disabled={disabled}
      onClick={() => onChange({rate: 2, days: 7})}>Skonto hinzufügen</button> : <>
      <label>Skonto in % <input aria-label="Skonto in %" type="number" min="0.01" max="100" step="0.01"
        value={Number.isFinite(value.rate) ? value.rate : ""} disabled={disabled}
        onChange={event => onChange({...value, rate: event.target.value === "" ? Number.NaN : Number(event.target.value)})} /></label>
      <label>Skontofrist in Tagen ab Rechnungsdatum <input aria-label="Skontofrist in Tagen ab Rechnungsdatum" type="number" min="1" step="1"
        value={Number.isFinite(value.days) ? value.days : ""} disabled={disabled}
        onChange={event => onChange({...value, days: event.target.value === "" ? Number.NaN : Number(event.target.value)})} /></label>
      <button type="button" className="wm-button wm-button-secondary" disabled={disabled} onClick={() => onChange(null)}>Skonto entfernen</button>
    </>}
  </section>;
}
