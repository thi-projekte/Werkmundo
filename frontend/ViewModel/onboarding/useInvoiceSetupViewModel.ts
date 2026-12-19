import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  INVOICE_SETUP_STORAGE_KEY,
  initialInvoiceSetup,
  type InvoiceSetupForm,
} from "../../Model/onboarding/setupForms";
import { updateOnboardingStatus } from "../../Model/onboarding/onboardingStatus";
import { getCurrentUser, saveCompanyData } from "../../infrastructure/api/userApi";
import { ApiError } from "../../infrastructure/http/apiClient";
import { getUserScopedStorageKey } from "../../infrastructure/storage/userStorage";

function readInvoiceSetup(): InvoiceSetupForm {
  const saved = sessionStorage.getItem(getUserScopedStorageKey(INVOICE_SETUP_STORAGE_KEY));
  if (!saved) return initialInvoiceSetup;

  try {
    return { ...initialInvoiceSetup, ...JSON.parse(saved) } as InvoiceSetupForm;
  } catch (error) {
    console.error("Die gespeicherten Rechnungsdaten konnten nicht gelesen werden:", error);
    return initialInvoiceSetup;
  }
}

export function useInvoiceSetupViewModel() {
  const navigate = useNavigate();
  const [form, setForm] = useState(readInvoiceSetup);
  const [error, setError] = useState("");
  const [isSaving, setIsSaving] = useState(false);

  useEffect(() => {
    let active = true;
    void getCurrentUser().then((user) => {
      if (!active) return;
      setForm((current) => {
        const taxId = user.taxIdType
          ?? (user.vatId ? "Umsatzsteuer-ID" : user.taxNumber ? "Steuernummer" : current.taxId);
        return {
          ...current,
          vatTreatment: user.vatTreatment ?? current.vatTreatment,
          taxId,
          taxNumber: taxId === "Umsatzsteuer-ID"
            ? user.vatId ?? current.taxNumber
            : user.taxNumber ?? current.taxNumber,
          invoicePrefix: user.invoicePrefix ?? current.invoicePrefix,
          paymentTerm: user.paymentTerms ?? current.paymentTerm,
          invoiceEmail: user.invoiceEmail ?? current.invoiceEmail,
          accountHolder: user.accountHolder ?? current.accountHolder,
          iban: user.iban ?? current.iban,
        };
      });
    }).catch((loadError: unknown) => {
      console.error("Rechnungsdaten konnten nicht aus dem Profil geladen werden:", loadError);
      if (active) setError("Gespeicherte Rechnungsdaten konnten nicht geladen werden. Du kannst sie erneut eingeben.");
    });
    return () => { active = false; };
  }, []);

  const updateField = <K extends keyof InvoiceSetupForm>(
    field: K,
    value: InvoiceSetupForm[K],
  ) => setForm((current) => ({ ...current, [field]: value }));

  const finishSetup = async () => {
    setError("");
    setIsSaving(true);
    try {
      await saveCompanyData({
        vatTreatment: form.vatTreatment,
        taxIdType: form.taxId,
        taxNumber: form.taxId === "Steuernummer" ? form.taxNumber : "",
        vatId: form.taxId === "Umsatzsteuer-ID" ? form.taxNumber : "",
        invoicePrefix: form.invoicePrefix,
        paymentTerms: form.paymentTerm,
        invoiceEmail: form.invoiceEmail,
        accountHolder: form.accountHolder,
        iban: form.iban,
      });
      sessionStorage.setItem(getUserScopedStorageKey(INVOICE_SETUP_STORAGE_KEY), JSON.stringify(form));
      updateOnboardingStatus({ invoices: true });
      navigate("/dashboard");
    } catch (storageError) {
      console.error("Die Rechnungsdaten konnten nicht gespeichert werden:", storageError);
      setError(storageError instanceof ApiError && storageError.status === 403
        ? "Die Rechnungsdaten können nur mit Inhaberrechten gespeichert werden."
        : storageError instanceof ApiError
          ? `Deine Angaben konnten nicht gespeichert werden (HTTP ${storageError.status}).`
          : storageError instanceof Error
            ? `Deine Angaben konnten nicht gespeichert werden: ${storageError.message}`
            : "Deine Angaben konnten nicht gespeichert werden. Bitte versuche es erneut.");
    } finally {
      setIsSaving(false);
    }
  };

  const skipSetup = () => navigate("/dashboard");

  return { error, finishSetup, form, isSaving, skipSetup, updateField };
}
