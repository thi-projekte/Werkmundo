import { Plus, Trash2, UserRound } from "lucide-react";
import { useNavigate } from "react-router-dom";
import { ProfileSelect } from "../dashboard/components/ProfileSelect";
import "../dashboard/components/dashboard.css";
import { SetupLayout } from "../shared/WerkmundoShell";
import { useCompanySetupViewModel } from "../../ViewModel/onboarding/useCompanySetupViewModel";
import { employeePlaceholder } from "../../Model/onboarding/setupForms";

export function EmployeeSetupView() {
  const navigate = useNavigate();
  const {
    addEmployee,
    continueToInvoices,
    skipEmployeeSetup,
    error,
    form,
    isSaving,
    loadWarning,
    removeEmployee,
    updateEmployee,
  } = useCompanySetupViewModel();

  return (
    <SetupLayout activeStep={2}>
      <form
        className="wm-setup-card"
        onSubmit={(event) => {
          event.preventDefault();
          void continueToInvoices();
        }}
      >
        <div className="wm-setup-intro">
          <div>
            <div className="wm-eyebrow"><span />Ersteinrichtung / Deine Mitarbeiter</div>
            <h1 className="wm-setup-title">Dein Team <em>einrichten.</em></h1>
          </div>
          <p>Lege Mitarbeitergruppen und Verrechnungssätze fest.<br />Du kannst diesen Schritt auch überspringen.</p>
        </div>

        <section className="wm-form-section wm-employees-section">
          <div className="wm-section-heading">
            <h2><UserRound aria-hidden="true" />Deine Mitarbeiter</h2>
            <button className="wm-add-button" type="button" onClick={addEmployee} aria-label="Mitarbeiter hinzufügen"><Plus size={19} /></button>
          </div>
          <div className="wm-employee-grid">
            {form.employees.map((employee, index) => (
              <div className="wm-employee-row" key={`employee-${index}`}>
                <label>Mitarbeitergruppe*<ProfileSelect onboarding placeholder={employeePlaceholder(index).group} value={employee.group} onChange={(value) => updateEmployee(index, "group", value)} label="Mitarbeitergruppe" options={[["", "Bitte auswählen"], ["Geselle", "Geselle"], ["Meister", "Meister"], ["Auszubildende", "Auszubildende"], ["Helfer", "Helfer"]]} /></label>
                <label>Verrechnungssatz netto*<span className="wm-rate-input"><input inputMode="decimal" placeholder={employeePlaceholder(index).hourlyRate} value={employee.hourlyRate} onChange={(event) => updateEmployee(index, "hourlyRate", event.target.value)} /><span>€/Std.</span></span></label>
                <button className="wm-employee-remove" type="button" onClick={() => removeEmployee(index)} aria-label={`Mitarbeitergruppe ${index + 1} entfernen`}><Trash2 size={16} /></button>
              </div>
            ))}
          </div>
        </section>
        {loadWarning && <p className="wm-setup-warning" role="status">{loadWarning}</p>}
        {error && <p className="wm-error" role="alert">{error}</p>}
        <div className="wm-setup-actions">
          <button className="wm-button wm-button-secondary" type="button" onClick={() => navigate("/einrichtung/unternehmen")}>Zurück</button>
          <button className="wm-button wm-button-secondary" type="button" onClick={skipEmployeeSetup} disabled={isSaving}>Überspringen</button>
          <button className="wm-button wm-button-primary" type="submit" disabled={isSaving}>{isSaving ? "Speichert …" : "Nächster Schritt"}</button>
        </div>
      </form>
    </SetupLayout>
  );
}
