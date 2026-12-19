import { useEffect, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import {
  COMPANY_SETUP_STORAGE_KEY,
  formatStreetAddress,
  initialCompanySetup,
  splitStreetAddress,
  type CompanySetupForm,
} from "../../Model/onboarding/setupForms";
import { updateOnboardingStatus } from "../../Model/onboarding/onboardingStatus";
import { getCurrentUser, getLaborRates, saveCompanyData, saveContactName, saveLaborRates } from "../../infrastructure/api/userApi";
import { ApiError } from "../../infrastructure/http/apiClient";
import { getUserScopedStorageKey } from "../../infrastructure/storage/userStorage";

function readCompanySetup(): CompanySetupForm {
  const saved = sessionStorage.getItem(getUserScopedStorageKey(COMPANY_SETUP_STORAGE_KEY));
  if (!saved) return initialCompanySetup;

  try {
    return { ...initialCompanySetup, ...JSON.parse(saved) } as CompanySetupForm;
  } catch (error) {
    console.error("Die gespeicherten Unternehmensdaten konnten nicht gelesen werden:", error);
    return initialCompanySetup;
  }
}

function describeSetupLoadError(loadError: unknown): string {
  if (loadError instanceof ApiError) {
    const detail = loadError.message.startsWith("HTTP") ? "" : ` ${loadError.message}`;
    if (loadError.status === 401) return `Die Anmeldung ist abgelaufen (HTTP 401).${detail}`;
    if (loadError.status === 403) return `Der Zugriff wurde verweigert (HTTP 403). Prüfe Inhaberrechte und E-Mail-Bestätigung.${detail}`;
    if (loadError.status === 502) return "Der User-Service ist vorübergehend nicht erreichbar (HTTP 502).";
    return `Der User-Service antwortet mit HTTP ${loadError.status}.${detail}`;
  }
  return loadError instanceof Error
    ? `Der User-Service ist nicht erreichbar: ${loadError.message}`
    : "Der User-Service ist nicht erreichbar.";
}

export function useCompanySetupViewModel() {
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const isCompanyStep = pathname === "/einrichtung/unternehmen";
  const isEmployeeStep = pathname === "/einrichtung/mitarbeiter";
  const [form, setForm] = useState(readCompanySetup);
  const [error, setError] = useState("");
  const [loadWarning, setLoadWarning] = useState("");
  const [isSaving, setIsSaving] = useState(false);
  const employeeFormChanged = useRef(false);
  const employeeSaveAttempted = useRef(false);

  useEffect(() => {
    let active = true;
    if (isCompanyStep) {
      void getCurrentUser().then((user) => {
        if (!active) return;
        setForm((current) => ({
          ...current,
          companyName: user.companyName ?? current.companyName,
          legalForm: user.legalForm ?? current.legalForm,
          trade: user.industry ?? current.trade,
          email: user.companyEmail ?? current.email,
          contact: [user.firstName, user.lastName].filter(Boolean).join(" ") || current.contact,
          phone: user.companyPhoneNumber ?? current.phone,
          street: formatStreetAddress(user.street, user.houseNumber) || current.street,
          postalCode: user.zipCode ?? current.postalCode,
          city: user.city ?? current.city,
          country: user.country ?? current.country,
        }));
      }).catch((loadError: unknown) => {
        console.error("Unternehmensdaten konnten nicht aus dem Profil geladen werden:", loadError);
        if (active) setLoadWarning(`Gespeicherte Unternehmensdaten konnten nicht geladen werden. ${describeSetupLoadError(loadError)} Du kannst sie hier erneut eingeben.`);
      });
    }

    if (isEmployeeStep) {
      void getLaborRates().then((employees) => {
        if (active && !employeeFormChanged.current && employees.length > 0) {
          setForm((current) => ({ ...current, employees }));
        }
      }).catch((loadError: unknown) => {
        console.error("Mitarbeiterdaten konnten nicht aus dem Profil geladen werden:", loadError);
        if (active && !employeeSaveAttempted.current) {
          setLoadWarning(`Gespeicherte Mitarbeiterdaten konnten nicht geladen werden: ${describeSetupLoadError(loadError)} Neue Einträge bleiben möglich.`);
        }
      });
    }

    return () => { active = false; };
  }, [isCompanyStep, isEmployeeStep]);

  const updateField = <K extends keyof CompanySetupForm>(
    field: K,
    value: CompanySetupForm[K],
  ) => setForm((current) => ({ ...current, [field]: value }));

  const updateEmployee = (
    index: number,
    field: "group" | "hourlyRate",
    value: string,
  ) => {
    employeeFormChanged.current = true;
    setForm((current) => ({
      ...current,
      employees: current.employees.map((employee, employeeIndex) =>
        employeeIndex === index ? { ...employee, [field]: value } : employee,
      ),
    }));
  };

  const addEmployee = () => {
    employeeFormChanged.current = true;
    setForm((current) => ({
      ...current,
      employees: [...current.employees, { group: "", hourlyRate: "" }],
    }));
  };

  const continueToEmployees = async () => {
    setError("");
    setIsSaving(true);
    try {
      const address = splitStreetAddress(form.street);
      await saveCompanyData({
        companyName: form.companyName,
        legalForm: form.legalForm,
        industry: form.trade,
        companyEmail: form.email,
        companyPhoneNumber: form.phone,
        street: address.street,
        houseNumber: address.houseNumber,
        zipCode: form.postalCode,
        city: form.city,
        country: form.country,
      });
      await saveContactName(form.contact);
      sessionStorage.setItem(getUserScopedStorageKey(COMPANY_SETUP_STORAGE_KEY), JSON.stringify(form));
      updateOnboardingStatus({ company: true });
      navigate("/einrichtung/mitarbeiter");
    } catch (storageError) {
      console.error("Die Unternehmensdaten konnten nicht gespeichert werden:", storageError);
      setError(storageError instanceof ApiError && storageError.status === 403
        ? "Die Einrichtung kann nur mit Inhaberrechten gespeichert werden."
        : storageError instanceof ApiError
          ? `Deine Angaben konnten nicht gespeichert werden (HTTP ${storageError.status}).`
          : storageError instanceof Error
            ? `Deine Angaben konnten nicht gespeichert werden: ${storageError.message}`
            : "Deine Angaben konnten nicht gespeichert werden. Bitte versuche es erneut.");
    } finally {
      setIsSaving(false);
    }
  };

  const skipSetup = () => navigate("/einrichtung/mitarbeiter");

  const removeEmployee = (index: number) => {
    employeeFormChanged.current = true;
    setForm((current) => ({
      ...current,
      employees: current.employees.filter((_, employeeIndex) => employeeIndex !== index),
    }));
  };

  const continueToInvoices = async () => {
    setError("");
    const enteredEmployees = form.employees.filter(
      (employee) => employee.group.trim() || employee.hourlyRate.trim(),
    );
    if (enteredEmployees.some((employee) => !employee.group.trim() || !employee.hourlyRate.trim())) {
      setError("Bitte fülle bei jedem begonnenen Eintrag Mitarbeitergruppe und Verrechnungssatz aus oder entferne ihn.");
      return;
    }
    employeeSaveAttempted.current = true;
    setLoadWarning("");
    const employees = enteredEmployees.map((employee) => ({
      group: employee.group.trim(),
      hourlyRate: employee.hourlyRate.trim(),
    }));
    setIsSaving(true);
    let draftSaved = false;
    try {
      sessionStorage.setItem(getUserScopedStorageKey(COMPANY_SETUP_STORAGE_KEY), JSON.stringify({ ...form, employees }));
      draftSaved = true;
      // Im Profil speichern: die KI-Angebotserstellung bepreist damit z. B. "7 Meisterstunden".
      await saveLaborRates(employees);
      updateOnboardingStatus({ employees: true });
      setLoadWarning("");
      navigate("/einrichtung/rechnungen");
    } catch (saveError) {
      console.error("Die Mitarbeiterdaten konnten nicht gespeichert werden:", saveError);
      const failure = saveError instanceof Error && saveError.message.startsWith("Bitte")
        ? saveError.message
        : saveError instanceof ApiError && saveError.status === 401
          ? "Deine Anmeldung ist abgelaufen. Bitte melde dich erneut an."
        : saveError instanceof ApiError && saveError.status === 403
          ? `Mitarbeiterdaten konnten nicht gespeichert werden: Zugriff verweigert. Prüfe, ob du als aktiver Inhaber mit bestätigter E-Mail angemeldet bist. ${saveError.message}`
          : saveError instanceof ApiError
              ? `Mitarbeiterdaten konnten nicht gespeichert werden: ${saveError.message.startsWith("HTTP") ? saveError.message : `${saveError.message} (HTTP ${saveError.status})`}.`
            : saveError instanceof Error
              ? `Deine Angaben konnten nicht gespeichert werden: ${saveError.message}`
              : "Deine Angaben konnten nicht gespeichert werden. Bitte versuche es erneut.";
      setError(`${draftSaved ? "Lokal zwischengespeichert, aber nicht in der Datenbank. " : "Lokales Zwischenspeichern fehlgeschlagen. "}${failure}`);
    } finally {
      setIsSaving(false);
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
    loadWarning,
    isSaving,
    updateEmployee,
    updateField,
  };
}
