import type { Discount } from "../../Model/document/discount";

export function DiscountFields({ value, disabled, onChange }: {
  value: Discount | null | undefined; disabled: boolean; onChange: (value: Discount | null) => void;
}) {
  return <section className="wm-profile-section wm-discount-fields" aria-label="Rabatt">
    {!value ? <button type="button" className="wm-button wm-button-secondary" disabled={disabled}
      onClick={() => onChange({rate: 1, target: "MATERIAL"})}>Rabatt hinzufügen</button> : <>
      <label>Rabatt auf <select aria-label="Rabatt auf" disabled={disabled} value={value.target}
        onChange={event => onChange({...value, target: event.target.value as Discount["target"]})}>
        <option value="MATERIAL">Material</option><option value="ARBEITSZEIT">Arbeitsstunden</option>
      </select></label>
      <label>Rabatt in % <input aria-label="Rabatt in %" type="number" min="0.01" max="100" step="0.01"
        value={Number.isFinite(value.rate) ? value.rate : ""} disabled={disabled}
        onChange={event => onChange({...value, rate: event.target.value === "" ? Number.NaN : Number(event.target.value)})} /></label>
      <button type="button" className="wm-button wm-button-secondary" disabled={disabled} onClick={() => onChange(null)}>Rabatt entfernen</button>
    </>}
  </section>;
}
export function PositionTypeSelect({value, disabled, onChange}: {value?: string; disabled: boolean; onChange: (value: string) => void}) {
  return <label className="wm-position-type">Positionsart <select aria-label="Positionsart" value={value || "OTHER"} disabled={disabled} onChange={event => onChange(event.target.value)}>
    <option value="OTHER">Sonstiges</option><option value="MATERIAL">Material</option>
    <option value="ARBEITSZEIT">Arbeitszeit</option><option value="ANFAHRT">Anfahrt</option>
  </select></label>;
}
