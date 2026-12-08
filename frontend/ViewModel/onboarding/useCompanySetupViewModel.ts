import { useState } from "react";
import { useNavigate } from "react-router-dom";
import {
  COMPANY_SETUP_STORAGE_KEY,
  initialCompanySetup,
  type CompanySetupForm,
} from "../../Model/onboarding/setupForms";
import { updateOnboardingStatus } from "../../Model/onboarding/onboardingStatus";
import { saveContactName, saveLaborRates } from "../../infrastructure/api/userApi";

function readCompanySetup(): CompanySetupForm {
  const saved = sessionStorage.getItem(COMPANY_SETUP_STORAGE_KEY);
  if (!saved) return initialCompanySetup;

  try {
    return { ...initialCompanySetup, ...JSON.parse(saved) } as CompanySetupForm;
  } catch (error) {
    console.error("Die gespeicherten Unternehmensdaten konnten nicht gelesen werden:", error);
    return initialCompanySetup;
  }
}

export function useCompanySetupViewModel() {
  const navigate = useNavigate();
  const [form, setForm] = useState(readCompanySetup);
  const [error, setError] = useState("");

  const updateField = <K extends keyof CompanySetupForm>(
    field: K,
    value: CompanySetupForm[K],
  ) => setForm((current) => ({ ...current, [field]: value }));

  const updateEmployee = (
    index: number,
    field: "group" | "hourlyRate",
    value: string,
  ) => {
    setForm((current) => ({
      ...current,
      employees: current.employees.map((employee, employeeIndex) =>
        employeeIndex === index ? { ...employee, [field]: value } : employee,
      ),
    }));
  };

  const addEmployee = () =>
    setForm((current) => ({
      ...current,
      employees: [...current.employees, { group: "Geselle", hourlyRate: "" }],
    }));

  const continueToEmployees = () => {
    setError("");
    try {
      sessionStorage.setItem(COMPANY_SETUP_STORAGE_KEY, JSON.stringify(form));
      updateOnboardingStatus({ company: true });
      // Nicht blockierend: Scheitert das Speichern, begrüßt das Dashboard nur mit "Willkommen".
      void saveContactName(form.contact).catch((nameError: unknown) => {
        console.warn("Ansprechpartner konnte nicht als Name gespeichert werden:", nameError);
      });
      navigate("/einrichtung/mitarbeiter");
    } catch (storageError) {
      console.error("Die Unternehmensdaten konnten nicht gespeichert werden:", storageError);
      setError("Deine Angaben konnten nicht gespeichert werden. Bitte versuche es erneut.");
    }
  };

  const skipSetup = () => navigate("/einrichtung/mitarbeiter");

  const removeEmployee = (index: number) =>
    setForm((current) => ({
      ...current,
      employees: current.employees.filter((_, employeeIndex) => employeeIndex !== index),
    }));

  const continueToInvoices = async () => {
    setError("");
    try {
      // Im Profil speichern: die KI-Angebotserstellung bepreist damit z. B. "7 Meisterstunden".
      await saveLaborRates(form.employees);
      sessionStorage.setItem(COMPANY_SETUP_STORAGE_KEY, JSON.stringify(form));
      updateOnboardingStatus({ employees: true });
      navigate("/einrichtung/rechnungen");
    } catch (saveError) {
      console.error("Die Mitarbeiterdaten konnten nicht gespeichert werden:", saveError);
      setError(saveError instanceof Error && saveError.message.startsWith("Bitte")
        ? saveError.message
        : "Deine Angaben konnten nicht gespeichert werden. Bitte versuche es erneut.");
    }
  };

  const skipEmployeeSetup = () => navigate("/einrichtung/rechnungen");

  return {
    addEmployee,
    continueToEmployees,
    continueToInvoices,
    skipEmployeeSetup,
    removeEmployee,
    skipSetup,
    error,
    form,
    updateEmployee,
    updateField,
  };
}
