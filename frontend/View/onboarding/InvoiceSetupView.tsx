import { Banknote, ReceiptText } from "lucide-react";
import type { FormEvent } from "react";
import { ProfileSelect } from "../dashboard/components/ProfileSelect";
import "../dashboard/components/dashboard.css";
import { SetupLayout } from "../shared/WerkmundoShell";
import { useInvoiceSetupViewModel } from "../../ViewModel/onboarding/useInvoiceSetupViewModel";
import { useNavigate } from "react-router-dom";

export function InvoiceSetupView() {
  const navigate = useNavigate();
  const { error, finishSetup, form, isSaving, skipSetup, updateField } = useInvoiceSetupViewModel();

  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    finishSetup();
  };

  return (
    <SetupLayout activeStep={3}>
      <form className="wm-setup-card" onSubmit={submit}>
        <div className="wm-setup-intro">
          <div>
            <div className="wm-eyebrow"><span />Ersteinrichtung / Deine Rechnungen</div>
            <h1 className="wm-setup-title">Bereit für <em>Rechnungen.</em></h1>
          </div>
          <p>Angebote sind auch ohne diese Angaben nutzbar, wenn du aber Rechnungen<br />erstellen willst, brauchen wir diese Informationen.</p>
        </div>

        <section className="wm-form-section">
          <h2><ReceiptText aria-hidden="true" />Steuern und Rechnungsangaben</h2>
          <div className="wm-form-grid">
            <label>Umsatzsteuerliche Behandlung*<ProfileSelect onboarding required value={form.vatTreatment} onChange={(value) => updateField("vatTreatment", value)} label="Umsatzsteuerliche Behandlung" options={[["", "Bitte auswählen"], ["Umsatzsteuerpflichtig", "Umsatzsteuerpflichtig"], ["Kleinunternehmer (§ 19 UStG)", "Kleinunternehmer (§ 19 UStG)"], ["Steuerbefreit", "Steuerbefreit"]]} /></label>
            <label>Steuerliche Kennung*<ProfileSelect onboarding required value={form.taxId} onChange={(value) => updateField("taxId", value)} label="Steuerliche Kennung" options={[["", "Bitte auswählen"], ["Steuernummer", "Steuernummer"], ["Umsatzsteuer-ID", "Umsatzsteuer-ID"]]} /></label>
            <label>Steuernummer oder USt-IdNr.*<input required value={form.taxNumber} onChange={(event) => updateField("taxNumber", event.target.value)} placeholder="Entsprechend deiner Auswahl" /></label>
            <label>Rechnungsnummer-Präfix*<input required value={form.invoicePrefix} onChange={(event) => updateField("invoicePrefix", event.target.value)} placeholder="z. B. RE-2026-" /></label>
            <label>Zahlungsziel*<ProfileSelect onboarding required placeholder="z. B. 14 Tage" value={form.paymentTerm} onChange={(value) => updateField("paymentTerm", value)} label="Zahlungsziel" options={[["14 Tage", "14 Tage"], ["7 Tage", "7 Tage"], ["30 Tage", "30 Tage"], ["Sofort fällig", "Sofort fällig"]]} /></label>
            <label>Rechnungs-E-Mail (optional)<input type="email" value={form.invoiceEmail} onChange={(event) => updateField("invoiceEmail", event.target.value)} placeholder="buchhaltung@deinefirma.de" /></label>
          </div>
          <p className="wm-form-note">Unser Tool wird dir fortlaufende, eindeutige Rechnungsnummern später automatisch vergeben. Du legst hier nur das Präfix fest.</p>
        </section>

        <section className="wm-form-section">
          <div className="wm-section-heading">
            <h2><Banknote aria-hidden="true" />Bankverbindung</h2>
            <span className="wm-recommendation">Für Überweisungen empfohlen</span>
          </div>
          <div className="wm-form-grid">
            <label>Kontoinhaber<input value={form.accountHolder} onChange={(event) => updateField("accountHolder", event.target.value)} placeholder="Name des Kontoinhabers" /></label>
            <label>IBAN<input value={form.iban} onChange={(event) => updateField("iban", event.target.value)} placeholder="DE00 0000 0000 0000 0000 00" /></label>
          </div>
          <p className="wm-form-note">Bankdaten sind für Überweisungen praktisch, aber nicht pauschal gesetzlich vorgeschrieben. Du kannst sie auch nachtragen, wenn du möchtest.</p>
        </section>

        {error && <p className="wm-error" role="alert">{error}</p>}
        <div className="wm-setup-actions">
          <button
            className="wm-button wm-button-secondary"
            type="button"
            onClick={() => navigate("/einrichtung/mitarbeiter")}
          >
            Zurück
          </button>

          <button
            className="wm-button wm-button-secondary"
            type="button"
            onClick={skipSetup}
            disabled={isSaving}
          >
            Überspringen
          </button>

          <button
            className="wm-button wm-button-primary"
            type="submit"
            disabled={isSaving}
          >
            {isSaving ? "Speichert …" : "Einrichtung abschließen"}
          </button>
        </div>
      </form>
    </SetupLayout>
  );
}
