import "../dashboard/components/dashboard.css";
import { ProfileSelect } from "../dashboard/components/ProfileSelect";
import { useEffect, useState, useRef, type Dispatch, type FormEvent, type ChangeEvent, type SetStateAction } from "react";
import { useSearchParams } from "react-router-dom";
import { BriefcaseBusiness, Check, ImagePlus, Minus, Plus, ReceiptText, Pencil, Trash2, UsersRound, Brush, X } from "lucide-react";
import { getCurrentUser, getLaborRates, getProfilePicturePreview, saveCompanyData, saveContactName, saveLaborRates, uploadProfilePicture } from "../../infrastructure/api/userApi";
import { ApiError } from "../../infrastructure/http/apiClient";
import {
  COMPANY_SETUP_STORAGE_KEY,
  companyLegalForms, companyTrades, withExistingCompanyOption,
  INVOICE_SETUP_STORAGE_KEY,
  initialCompanySetup,
  initialInvoiceSetup,
  formatStreetAddress,
  splitStreetAddress,
  type Employee,
  type CompanySetupForm,
  type InvoiceSetupForm,
} from "../../Model/onboarding/setupForms";
import { PLAN_STORAGE_KEY } from "../../Model/subscription/plans";

import { useCatalogUploadViewModel } from "../../ViewModel/catalog/useCatalogUploadViewModel";
import { getUserScopedStorageKey } from "../../infrastructure/storage/userStorage";

type ProfileTab = "unternehmen" | "rechnungen" | "produktkatalog" | "abo";

function readStoredForm<T>(key: string, initialValue: T): { value: T; error: string } {
  try {
    const stored = sessionStorage.getItem(key);
    return {
      value: stored ? { ...initialValue, ...JSON.parse(stored) } : initialValue,
      error: "",
    };
  } catch (error) {
    console.error("Profilangaben konnten nicht geladen werden:", error);
    return {
      value: initialValue,
      error: "Gespeicherte Profilangaben konnten nicht geladen werden.",
    };
  }
}

const plans = [
  { id: "kompakt", label: "KOMPAKT", offers: 20, price: "39,99", description: "Für den Einstieg und gelegentliche Angebote." },
  { id: "alltag", label: "ALLTAG", offers: 40, price: "54,99", description: "Für Betriebe mit regelmäßigen Angebotsbedarf." },
  { id: "vielnutzer", label: "VIELNUTZER", offers: 60, price: "67,99", description: "Für Betriebe mit hohem Angebotsvolumen." },
] as const;

type PlanId = (typeof plans)[number]["id"];

function readStoredPlan(): { value: PlanId; error: string } {
  try {
    const stored = sessionStorage.getItem(getUserScopedStorageKey(PLAN_STORAGE_KEY));
    return {
      value: plans.find((plan) => plan.id === stored)?.id ?? "alltag",
      error: "",
    };
  } catch (error) {
    console.error("Tarifauswahl konnte nicht geladen werden:", error);
    return { value: "alltag", error: "Gespeicherte Tarifauswahl konnte nicht geladen werden." };
  }
}

export function ProfileView() {
  const catalogUpload = useCatalogUploadViewModel();
  const companySetupStorageKey = getUserScopedStorageKey(COMPANY_SETUP_STORAGE_KEY);
  const invoiceSetupStorageKey = getUserScopedStorageKey(INVOICE_SETUP_STORAGE_KEY);
  const planStorageKey = getUserScopedStorageKey(PLAN_STORAGE_KEY);
  const [initialCompany] = useState(() => readStoredForm(companySetupStorageKey, initialCompanySetup));
  const [initialInvoice] = useState(() => readStoredForm(invoiceSetupStorageKey, initialInvoiceSetup));
  const [initialPlan] = useState(readStoredPlan);
  const [searchParams, setSearchParams] = useSearchParams();
  const tabValue = searchParams.get("tab");
  const tab: ProfileTab = tabValue === "rechnungen" || tabValue === "produktkatalog" || tabValue === "abo" ? tabValue : "unternehmen";
  const [company, setCompany] = useState<CompanySetupForm>(initialCompany.value);
  const [invoice, setInvoice] = useState<InvoiceSetupForm>(initialInvoice.value);
  const [editingCompany, setEditingCompany] = useState(false);
  const [editingEmployees, setEditingEmployees] = useState(false);
  const [savingEmployees, setSavingEmployees] = useState(false);
  const [pendingPhoto, setPendingPhoto] = useState<File | null>(null);
  const [photoPreview, setPhotoPreview] = useState("");
  const [selectedPlan, setSelectedPlan] = useState<PlanId>(initialPlan.value);
  const [companyPhoto, setCompanyPhoto] = useState("");
  const [photoBusy, setPhotoBusy] = useState(false);
  const [photoError, setPhotoError] = useState("");
  const [photoNotice, setPhotoNotice] = useState("");
  const [photoMode, setPhotoMode] = useState<"view" | "edit" | null>(null);
  const [zoom, setZoom] = useState(1);
  const [offsetX, setOffsetX] = useState(0);
  const [offsetY, setOffsetY] = useState(0);
  const [photoSize, setPhotoSize] = useState({ width: 1, height: 1 });
  const photoInput = useRef<HTMLInputElement>(null);
  const photoDialog = useRef<HTMLDialogElement>(null);
  useEffect(() => { const dialog = photoDialog.current; if (photoMode && dialog && !dialog.open) dialog.showModal(); }, [photoMode]);
  const dragStart = useRef<{ x: number; y: number; ox: number; oy: number } | null>(null);
  const source = photoPreview || companyPhoto;
  const scale = Math.max(1 / photoSize.width, 1 / photoSize.height) * zoom;
  const cropWidth = photoSize.width * scale;
  const cropHeight = photoSize.height * scale;
  const resetCrop = () => { setZoom(1); setOffsetX(0); setOffsetY(0); };
  const closePhoto = () => { setPhotoMode(null); setPendingPhoto(null); setPhotoError(""); resetCrop(); };
  useEffect(() => { if (tab !== "unternehmen") { setPhotoMode(null); setPendingPhoto(null); setPhotoError(""); setPhotoNotice(""); } }, [tab]);
  const [notice, setNotice] = useState("");
  const [error, setError] = useState(initialCompany.error || initialInvoice.error || initialPlan.error);

  useEffect(() => {
    let cancelled = false;
    void getCurrentUser().then(async (user) => {
      const companyData = {
        companyName: user.companyName ?? initialCompany.value.companyName,
        legalForm: user.legalForm ?? initialCompany.value.legalForm,
        trade: user.industry ?? initialCompany.value.trade,
        email: user.companyEmail ?? initialCompany.value.email,
        contact: [user.firstName, user.lastName].filter(Boolean).join(" ") || initialCompany.value.contact,
        phone: user.companyPhoneNumber ?? initialCompany.value.phone,
        street: formatStreetAddress(user.street, user.houseNumber) || initialCompany.value.street,
        postalCode: user.zipCode ?? initialCompany.value.postalCode,
        city: user.city ?? initialCompany.value.city,
        country: user.country ?? initialCompany.value.country,
      };
      const taxId = user.taxIdType
        ?? (user.vatId ? "Umsatzsteuer-ID" : user.taxNumber ? "Steuernummer" : initialInvoice.value.taxId);
      const invoiceData = {
        vatTreatment: user.vatTreatment ?? initialInvoice.value.vatTreatment,
        taxId,
        taxNumber: taxId === "Umsatzsteuer-ID"
          ? user.vatId ?? initialInvoice.value.taxNumber
          : user.taxNumber ?? initialInvoice.value.taxNumber,
        invoicePrefix: user.invoicePrefix ?? initialInvoiceSetup.invoicePrefix,
        paymentTerm: user.paymentTerms ?? initialInvoiceSetup.paymentTerm,
        invoiceEmail: user.invoiceEmail ?? initialInvoice.value.invoiceEmail,
        accountHolder: user.accountHolder ?? initialInvoice.value.accountHolder,
        iban: user.iban ?? initialInvoice.value.iban,
      };
      if (!cancelled) {
        setCompany(current => ({ ...current, ...companyData }));
        setInvoice(invoiceData);
        try {
          const savedCompany = readStoredForm(companySetupStorageKey, initialCompanySetup).value;
          sessionStorage.setItem(companySetupStorageKey, JSON.stringify({ ...savedCompany, ...companyData }));
          sessionStorage.setItem(invoiceSetupStorageKey, JSON.stringify(invoiceData));
        } catch (storageError) {
          console.error("Profilangaben konnten nicht lokal zwischengespeichert werden:", storageError);
        }
      }
      if (user.profilePictureUrl) {
        try {
          const preview = await getProfilePicturePreview(user.profilePictureUrl);
          if (!cancelled) setCompanyPhoto(preview);
          else URL.revokeObjectURL(preview);
        } catch (photoLoadError) {
          console.error("Unternehmensfoto konnte nicht geladen werden:", photoLoadError);
          if (!cancelled) setPhotoError("Profilbild konnte nicht geladen werden.");
        }
      }
    }).catch((loadError: unknown) => {
      console.error("Profilangaben konnten nicht geladen werden:", loadError);
      if (!cancelled) {
        setError(loadError instanceof ApiError
          ? `Profilangaben konnten nicht geladen werden (HTTP ${loadError.status}).`
          : "Profilangaben konnten nicht geladen werden. Bitte lade die Seite erneut.");
      }
    });
    return () => { cancelled = true; };
  }, []);

  useEffect(() => {
    if (!pendingPhoto) { setPhotoPreview(""); return; }
    const url = URL.createObjectURL(pendingPhoto);
    setPhotoPreview(url);
    return () => URL.revokeObjectURL(url);
  }, [pendingPhoto]);

  useEffect(() => () => { if (companyPhoto) URL.revokeObjectURL(companyPhoto); }, [companyPhoto]);

  // Verrechnungssätze liegen im Profil (Datenbank); die KI bepreist damit z. B. "7 Meisterstunden".
  useEffect(() => {
    let cancelled = false;
    void getLaborRates().then((employees) => {
      if (cancelled || editingEmployees) return;
      setCompany(current => ({ ...current, employees }));
      const saved = readStoredForm(companySetupStorageKey, initialCompanySetup).value;
      sessionStorage.setItem(companySetupStorageKey, JSON.stringify({ ...saved, employees }));
    }).catch((loadError: unknown) => {
      console.error("Verrechnungssätze konnten nicht geladen werden:", loadError);
    });
    return () => { cancelled = true; };
  }, [editingEmployees]);

  const saveEmployees = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError("");
    const enteredEmployees = company.employees.filter(
      employee => employee.group.trim() || employee.hourlyRate.trim(),
    );
    if (enteredEmployees.some(employee => !employee.group.trim() || !employee.hourlyRate.trim())) {
      setError("Bitte fülle bei jedem begonnenen Eintrag Mitarbeitergruppe und Verrechnungssatz aus oder entferne ihn.");
      return;
    }
    const employees = enteredEmployees.map(employee => ({
      group: employee.group.trim(),
      hourlyRate: employee.hourlyRate.trim(),
    }));
    setSavingEmployees(true);
    let draftSaved = false;
    try {
      const saved = readStoredForm(companySetupStorageKey, initialCompanySetup).value;
      sessionStorage.setItem(companySetupStorageKey, JSON.stringify({ ...saved, employees }));
      draftSaved = true;
      await saveLaborRates(employees);
      setCompany(current => ({ ...current, employees }));
      setEditingEmployees(false);
      setNotice("Mitarbeiter gespeichert.");
    } catch (saveError) {
      console.error("Mitarbeiter konnten nicht gespeichert werden:", saveError);
      let failure: string;
      if (saveError instanceof ApiError && saveError.status === 403) {
        failure = `Zugriff verweigert. Prüfe, ob du als aktiver Inhaber angemeldet bist. ${saveError.message}`;
      } else if (saveError instanceof ApiError && saveError.status === 401) {
        failure = "Deine Anmeldung ist abgelaufen. Bitte melde dich erneut an.";
      } else if (saveError instanceof ApiError) {
        failure = `${saveError.message} (HTTP ${saveError.status}).`;
      } else if (saveError instanceof Error && saveError.message.startsWith("Bitte")) {
        failure = saveError.message;
      } else if (saveError instanceof Error) {
        failure = saveError.message;
      } else {
        failure = "Bitte versuche es erneut.";
      }
      setError(`${draftSaved ? "Lokal zwischengespeichert, aber nicht in der Datenbank. " : "Lokales Zwischenspeichern fehlgeschlagen. "}${failure}`);
    } finally {
      setSavingEmployees(false);
    }
  };

  const cancelEmployees = () => {
    setCompany(current => ({ ...current, employees: readStoredForm(companySetupStorageKey, initialCompanySetup).value.employees }));
    setEditingEmployees(false);
    setError("");
    setNotice("");
  };

  const startEditingEmployees = () => {
    setCompany(current => {
      const lastEmployee = current.employees[current.employees.length - 1];
      if (lastEmployee && !lastEmployee.group.trim() && !lastEmployee.hourlyRate.trim()) return current;
      return { ...current, employees: [...current.employees, { group: "", hourlyRate: "" }] };
    });
    setEditingEmployees(true);
  };

  const saveCompany = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError("");
    try {
      const address = splitStreetAddress(company.street);
      await saveCompanyData({
        companyName: company.companyName,
        legalForm: company.legalForm,
        industry: company.trade,
        companyEmail: company.email,
        companyPhoneNumber: company.phone,
        street: address.street,
        houseNumber: address.houseNumber,
        zipCode: company.postalCode,
        city: company.city,
        country: company.country,
      });
      await saveContactName(company.contact);
      sessionStorage.setItem(companySetupStorageKey, JSON.stringify({ ...company, employees: readStoredForm(companySetupStorageKey, initialCompanySetup).value.employees }));
      setEditingCompany(false);
      setNotice("Unternehmensangaben gespeichert.");
    } catch (saveError) {
      console.error("Unternehmensangaben konnten nicht gespeichert werden:", saveError);
      setError(saveError instanceof ApiError && saveError.status === 403
        ? "Unternehmensangaben können nur mit Inhaberrechten gespeichert werden."
        : saveError instanceof ApiError
          ? `Unternehmensangaben konnten nicht gespeichert werden (HTTP ${saveError.status}).`
          : saveError instanceof Error
            ? `Unternehmensangaben konnten nicht gespeichert werden: ${saveError.message}`
            : "Unternehmensangaben konnten nicht gespeichert werden.");
    }
  };

  const saveInvoice = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    setError("");
    try {
      await saveCompanyData({
        vatTreatment: invoice.vatTreatment,
        taxIdType: invoice.taxId,
        taxNumber: invoice.taxId === "Steuernummer" ? invoice.taxNumber : "",
        vatId: invoice.taxId === "Umsatzsteuer-ID" ? invoice.taxNumber : "",
        invoicePrefix: invoice.invoicePrefix,
        paymentTerms: invoice.paymentTerm,
        invoiceEmail: invoice.invoiceEmail,
        accountHolder: invoice.accountHolder,
        iban: invoice.iban,
      });
      sessionStorage.setItem(invoiceSetupStorageKey, JSON.stringify(invoice));
      setNotice("Rechnungsangaben gespeichert.");
    } catch (saveError) {
      console.error("Rechnungsangaben konnten nicht gespeichert werden:", saveError);
      setError(saveError instanceof ApiError && saveError.status === 403
        ? "Rechnungsangaben können nur mit Inhaberrechten gespeichert werden."
        : saveError instanceof ApiError
          ? `Rechnungsangaben konnten nicht gespeichert werden (HTTP ${saveError.status}).`
          : saveError instanceof Error
            ? `Rechnungsangaben konnten nicht gespeichert werden: ${saveError.message}`
            : "Rechnungsangaben konnten nicht gespeichert werden.");
    }
  };

  const savePlan = () => {
    setError("");
    try {
      sessionStorage.setItem(planStorageKey, selectedPlan);
      setNotice("Deine Tarifauswahl wurde für diese Sitzung gespeichert.");
    } catch (saveError) {
      console.error("Tarifauswahl konnte nicht gespeichert werden:", saveError);
      setError("Tarifauswahl konnte nicht gespeichert werden.");
    }
  };

  const cancelCompanyEdit = () => {
    setCompany(current => ({ ...readStoredForm(companySetupStorageKey, initialCompanySetup).value, employees: current.employees }));
    setEditingCompany(false);
    setError("");
    setNotice("");
  };

  const cancelInvoiceEdit = () => {
    const stored = readStoredForm(INVOICE_SETUP_STORAGE_KEY, initialInvoiceSetup);
    setInvoice({ ...stored.value });
    setError(stored.error);
    setNotice(stored.error ? "" : "Ungespeicherte Rechnungsänderungen wurden verworfen.");
  };

  const cancelPlanEdit = () => {
    const storedPlan = readStoredPlan();
    setSelectedPlan(storedPlan.value);
    setError(storedPlan.error);
    setNotice("");
  };

  const updateCompany = (field: keyof CompanySetupForm, value: string) => {
    setCompany((current) => ({ ...current, [field]: value }));
  };
  const updateInvoice = (field: keyof InvoiceSetupForm, value: string) => {
    setInvoice((current) => ({ ...current, [field]: value }));
  };

  const selectPhoto = (event: ChangeEvent<HTMLInputElement>) => {
                  const file = event.target.files?.[0]; event.currentTarget.value = "";
                  if (!file) return;
                  setPhotoNotice(""); setPhotoError("");
                  if (file.size > 5 * 1024 * 1024 || !file.size || (file.type && !["image/jpeg", "image/png", "image/webp"].includes(file.type))) { setPhotoError("Bitte ein JPEG-, PNG- oder WebP-Bild bis 5 MB auswählen."); return; }
                  resetCrop(); setPendingPhoto(file); setPhotoMode("edit");
                  };

  const openPhotoEditor = () => {
    setPhotoError("");
    resetCrop();
    setPhotoMode("edit");
  };

  const changeCompanyPhoto = async () => {
    if (!source || photoBusy) return;
    setPhotoError(""); setPhotoNotice(""); setPhotoBusy(true);
    try {
      const image = new Image();
      image.src = source;
      await image.decode();
      const canvas = document.createElement("canvas");
      canvas.width = canvas.height = 512;
      const ctx = canvas.getContext("2d");
      if (!ctx) throw new Error("Bildbearbeitung nicht verfügbar");
      const factor = Math.max(512 / image.naturalWidth, 512 / image.naturalHeight) * zoom;
      const w = image.naturalWidth * factor, h = image.naturalHeight * factor;
      ctx.fillStyle = "#fff"; ctx.fillRect(0, 0, 512, 512);
      ctx.drawImage(image, (512-w)/2 + offsetX*(w-512)/2, (512-h)/2 + offsetY*(h-512)/2, w, h);
      const blob = await new Promise<Blob>((resolve, reject) => canvas.toBlob(b => b ? resolve(b) : reject(new Error("Bild konnte nicht erstellt werden")), "image/jpeg", 0.92));
      const file = new File([blob], "profilbild.jpg", { type: "image/jpeg" });
      await uploadProfilePicture(file);
      setCompanyPhoto(URL.createObjectURL(file));
      closePhoto(); setPhotoNotice("Profilbild wurde gespeichert.");
    } catch (uploadError) {
      console.error("Unternehmensfoto konnte nicht hochgeladen werden:", uploadError);
      setPhotoError(uploadError instanceof TypeError ? "Der Bildserver ist momentan nicht erreichbar. Bitte Verbindung prüfen und erneut versuchen." : uploadError instanceof Error ? uploadError.message : "Profilbild konnte nicht gespeichert werden.");
    } finally { setPhotoBusy(false); }
  };

  return (
    <div className="dashboard-page wm-dashboard wm-profile-page">
      <header className="wm-dashboard-heading">
        <div>
          <h1>Dein <span>Profil</span></h1>
          <p className="wm-dashboard-description">Verwalte deine Unternehmens- und Rechnungseinstellungen.</p>
        </div>
      </header>

      <section className="wm-list-panel wm-profile-panel">
        <div className="wm-profile-tabs" role="tablist" aria-label="Profileinstellungen">
          <button type="button" role="tab" aria-selected={tab === "unternehmen"} className={tab === "unternehmen" ? "is-active" : ""} onClick={() => setSearchParams({ tab: "unternehmen" })}>Unternehmen</button>
          <button type="button" role="tab" aria-selected={tab === "rechnungen"} className={tab === "rechnungen" ? "is-active" : ""} onClick={() => setSearchParams({ tab: "rechnungen" })}>Rechnungen</button>
          <button type="button" role="tab" aria-selected={tab === "produktkatalog"} className={tab === "produktkatalog" ? "is-active" : ""} onClick={() => setSearchParams({ tab: "produktkatalog" })}>Produktkatalog</button>
          <button type="button" role="tab" aria-selected={tab === "abo"} className={tab === "abo" ? "is-active" : ""} onClick={() => setSearchParams({ tab: "abo" })}>Abo-Modell</button>
        </div>

        {notice && <p className="wm-dashboard-feedback wm-dashboard-success" role="status">{notice}</p>}
        {error && <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">{error}</p>}

        {tab === "unternehmen" && (
          <div className="wm-profile-content wm-company-content">
            <section className="wm-profile-company-card">
              <div className="wm-profile-avatar-wrap">
                {companyPhoto ? (
                  <button type="button" className="wm-profile-company-mark wm-photo-avatar" aria-label="Profilbild ansehen" onClick={() => { setPhotoError(""); setPhotoMode("view"); }}>
                    <img src={companyPhoto} alt="Profilbild" />
                  </button>
                ) : (
                  <div className="wm-profile-company-mark"><BriefcaseBusiness size={22} aria-hidden="true" /></div>
                )}
                <button type="button" className="wm-profile-photo-edit" aria-label="Profilbild ändern" title="Profilbild ändern" disabled={photoBusy} onClick={openPhotoEditor}>
                  <Pencil size={14} aria-hidden="true" />
                </button>
              </div>
              <span className="wm-photo-company-name">
                <strong>{company.companyName || "Dein Unternehmen"}</strong>
                <small>{company.trade || "Unternehmensprofil"}</small>
              </span>
              <div className="wm-photo-actions">
                <button type="button" className="wm-photo-select" disabled={photoBusy} onClick={openPhotoEditor}><ImagePlus size={18} /> Profilbild ändern</button>
                {!photoMode && <input ref={photoInput} hidden type="file" accept="image/jpeg,image/png,image/webp" disabled={photoBusy} onChange={selectPhoto} />}
              </div>
            </section>

            {!photoMode && photoError && <p className="wm-photo-feedback wm-dashboard-error" role="alert">{photoError}</p>}
            {photoNotice && <p className="wm-photo-feedback wm-dashboard-success" role="status">{photoNotice}</p>}
            {photoMode && <dialog ref={photoDialog} className="wm-photo-dialog" aria-labelledby="wm-photo-dialog-title" onCancel={event => { event.preventDefault(); if (!photoBusy) closePhoto(); }}>
              <div className="wm-photo-modal">
                <input ref={photoInput} hidden type="file" accept="image/jpeg,image/png,image/webp" disabled={photoBusy} onChange={selectPhoto} />
                <div className="wm-section-heading"><h2 id="wm-photo-dialog-title">{photoMode === "edit" ? "Profilbild bearbeiten" : "Profilbild"}</h2><button type="button" className="wm-add-button" disabled={photoBusy} onClick={closePhoto} aria-label="Schließen"><X size={19}/></button></div>
                {photoMode === "view" ? <img className="wm-photo-large" src={companyPhoto} alt="Profilbild in Großansicht" /> : source ? <>
                  <p className="wm-photo-instruction">Verschiebe das Bild und passe den Ausschnitt mit den Reglern an.</p>
                  <div className="wm-photo-crop" onPointerDown={event => { event.currentTarget.setPointerCapture(event.pointerId); dragStart.current = { x: event.clientX, y: event.clientY, ox: offsetX, oy: offsetY }; }} onPointerUp={() => { dragStart.current = null; }} onPointerCancel={() => { dragStart.current = null; }} onPointerMove={event => { const start = dragStart.current; if (!start) return; const size = event.currentTarget.clientWidth; const clamp = (n: number) => Math.max(-1, Math.min(1, n)); if (cropWidth > 1) setOffsetX(clamp(start.ox + 2*(event.clientX-start.x)/(size*(cropWidth-1)))); if (cropHeight > 1) setOffsetY(clamp(start.oy + 2*(event.clientY-start.y)/(size*(cropHeight-1)))); }}>
                    {source && <img draggable={false} src={source} alt="Bildausschnitt" onLoad={event => setPhotoSize({ width: event.currentTarget.naturalWidth, height: event.currentTarget.naturalHeight })} onError={() => setPhotoError("Diese Bilddatei konnte nicht gelesen werden.")} style={{width: `${cropWidth*100}%`, height: `${cropHeight*100}%`, left: `${(1-cropWidth)*50 + offsetX*(cropWidth-1)*50}%`, top: `${(1-cropHeight)*50 + offsetY*(cropHeight-1)*50}%`}} />}
                  </div>
                  <label className="wm-photo-range">Zoom <input type="range" min="1" max="3" step="0.01" value={zoom} onChange={e => setZoom(Number(e.target.value))}/></label>
                  <label className="wm-photo-range">Horizontal <input type="range" min="-1" max="1" step="0.01" value={offsetX} onChange={e => setOffsetX(Number(e.target.value))}/></label>
                  <label className="wm-photo-range">Vertikal <input type="range" min="-1" max="1" step="0.01" value={offsetY} onChange={e => setOffsetY(Number(e.target.value))}/></label>
                </> : <p className="wm-photo-instruction">Wähle ein Bild aus, um dein Profilbild zu ändern.</p>}
                {photoMode === "edit" && <div className="wm-photo-upload-area">
                  <button type="button" className="wm-photo-upload-circle" disabled={photoBusy} aria-label="Neues Bild auswählen" onClick={() => photoInput.current?.click()}><ImagePlus size={28} aria-hidden="true" /></button>
                  <span>Neues Bild</span>
                </div>}
                {photoError && <p className="wm-photo-feedback wm-dashboard-error" role="alert">{photoError}</p>}
                <div className="wm-photo-actions wm-photo-modal-footer">
                  {photoMode === "view" ? <button type="button" className="wm-button wm-button-primary" onClick={() => { resetCrop(); setPhotoMode("edit"); }}><Brush size={18}/> Bearbeiten</button> : <>
                    <button type="button" className="wm-button wm-button-secondary" disabled={photoBusy} onClick={closePhoto}>Abbrechen</button>
                    <button type="button" className="wm-button wm-button-primary" disabled={photoBusy || !source} onClick={() => void changeCompanyPhoto()}>{photoBusy ? "Speichert …" : "Bild speichern"}</button>
                  </>}
                </div>
              </div>
            </dialog>}

            {editingCompany ? (
              <form className="wm-profile-form" onSubmit={saveCompany}>
                <section className="wm-profile-section">
                  <div className="wm-section-heading"><h2><BriefcaseBusiness size={17} aria-hidden="true" />Dein Unternehmen</h2><button className="wm-add-button" type="button" onClick={cancelCompanyEdit} aria-expanded={true} aria-label="Unternehmensbearbeitung schließen" title="Ungespeicherte Änderungen verwerfen und schließen"><Minus size={19} /></button></div>
                  <div className="wm-profile-data-grid">
                    <label>Firmenname<input value={company.companyName} onChange={(event) => updateCompany("companyName", event.target.value)} /></label>
                    <label>Rechtsform<ProfileSelect label="Rechtsform" value={company.legalForm} onChange={(value) => updateCompany("legalForm", value)} options={withExistingCompanyOption(companyLegalForms, company.legalForm)} /></label>
                    <label>Branche/Gewerk<ProfileSelect label="Branche/Gewerk" value={company.trade} onChange={(value) => updateCompany("trade", value)} options={withExistingCompanyOption(companyTrades, company.trade)} /></label>
                    <label>Geschäftliche E-Mail<input type="email" value={company.email} onChange={(event) => updateCompany("email", event.target.value)} /></label>
                    <label>Ansprechpartner<input value={company.contact} onChange={(event) => updateCompany("contact", event.target.value)} /></label>
                    <label>Telefonnummer<input type="tel" value={company.phone} onChange={(event) => updateCompany("phone", event.target.value)} /></label>
                    <label>Straße und Hausnummer<input value={company.street} onChange={(event) => updateCompany("street", event.target.value)} /></label>
                    <label>Postleitzahl<input value={company.postalCode} onChange={(event) => updateCompany("postalCode", event.target.value)} /></label>
                    <label>Ort<input value={company.city} onChange={(event) => updateCompany("city", event.target.value)} /></label>
                    <label>Land<input value={company.country} onChange={(event) => updateCompany("country", event.target.value)} placeholder="z. B. Deutschland" /></label>
                  </div>
                </section>
                <div className="wm-profile-actions">
                  <button className="wm-button wm-button-secondary" type="button" onClick={cancelCompanyEdit}>Abbrechen</button>
                  <button className="wm-button wm-button-primary" type="submit">Speichern</button>
                </div>
              </form>
            ) : (
              <>
                <section className="wm-profile-section">
                  <div className="wm-section-heading">
                    <h2><BriefcaseBusiness size={17} aria-hidden="true" />Dein Unternehmen</h2>
                    <div className="wm-profile-heading-actions">
                      <button className="wm-add-button" type="button" onClick={() => setEditingCompany(true)} aria-expanded={false} aria-label="Unternehmen bearbeiten"><Pencil size={16} aria-hidden="true" /></button>
                    </div>
                  </div>
                  <dl className="wm-profile-data-grid">
                    <ProfileDatum label="Firmenname" value={company.companyName} />
                    <ProfileDatum label="Rechtsform" value={company.legalForm} />
                    <ProfileDatum label="Branche/Gewerk" value={company.trade} />
                    <ProfileDatum label="Geschäftliche E-Mail" value={company.email} />
                    <ProfileDatum label="Ansprechpartner" value={company.contact} />
                    <ProfileDatum label="Geschäftliche Telefonnummer" value={company.phone} />
                    <ProfileDatum label="Straße und Hausnummer" value={company.street} />
                    <ProfileDatum label="Postleitzahl" value={company.postalCode} />
                    <ProfileDatum label="Ort" value={company.city} />
                    <ProfileDatum label="Land" value={company.country} />
                  </dl>
                </section>
              </>
            )}
            {editingEmployees ? (
              <form className="wm-profile-form" onSubmit={saveEmployees}>
                <EmployeeEditor company={company} setCompany={setCompany} onClose={cancelEmployees} />
                <div className="wm-profile-actions">
                  <button className="wm-button wm-button-secondary" type="button" onClick={cancelEmployees} disabled={savingEmployees}>Abbrechen</button>
                  <button className="wm-button wm-button-primary" type="submit" disabled={savingEmployees}>{savingEmployees ? "Speichert …" : "Speichern"}</button>
                </div>
              </form>
            ) : (
                <section className="wm-profile-section">
                  <div className="wm-section-heading">
                    <h2><UsersRound size={17} aria-hidden="true" />Deine Mitarbeiter</h2>
                    <div className="wm-profile-heading-actions"><button className="wm-add-button" type="button" onClick={startEditingEmployees} aria-expanded={false} aria-label="Mitarbeiter hinzufügen"><Plus size={19} /></button></div>
                  </div>
                  {company.employees.length ? (
                    <ul className="wm-employee-list">
                      {company.employees.map((employee, index) => (
                        <li key={`${employee.group}-${index}`}>
                          <span>{employee.group}</span>
                          <strong>{employee.hourlyRate || "—"} €/Std.</strong>
                          <Check size={15} aria-hidden="true" />
                        </li>
                      ))}
                    </ul>
                  ) : <p className="wm-empty-state">Noch keine Mitarbeiter hinzugefügt.</p>}
                </section>
            )}
          </div>
        )}

        {tab === "rechnungen" && (
          <form className="wm-profile-form wm-invoice-content" onSubmit={saveInvoice}>
            <section className="wm-profile-section">
              <div className="wm-section-heading"><h2><ReceiptText size={17} aria-hidden="true" />Steuern und Rechnungsangaben</h2></div>
              <div className="wm-profile-data-grid">
                <label>Umsatzsteuerliche Behandlung<ProfileSelect value={invoice.vatTreatment} onChange={value => updateInvoice("vatTreatment", value)} options={[["Regelbesteuerung", "Regelbesteuerung"], ["Kleinunternehmerregelung", "Kleinunternehmerregelung"]]} label="Umsatzsteuerliche Behandlung" /></label>
                <label>Steuerliche Kennung<input value={invoice.taxId} onChange={(event) => updateInvoice("taxId", event.target.value)} /></label>
                <label>Steuernummer<input value={invoice.taxNumber} onChange={(event) => updateInvoice("taxNumber", event.target.value)} /></label>
                <label>Rechnungsnummer-Präfix<input value={invoice.invoicePrefix} onChange={(event) => updateInvoice("invoicePrefix", event.target.value)} placeholder="z. B. RE-2026-" /></label>
                <label>Zahlungsziel<ProfileSelect placeholder="z. B. 14 Tage" value={invoice.paymentTerm} onChange={value => updateInvoice("paymentTerm", value)} options={[["14 Tage", "14 Tage"], ["7 Tage", "7 Tage"], ["30 Tage", "30 Tage"]]} label="Zahlungsziel" /></label>
                <label>Rechnungs-E-Mail<input type="email" value={invoice.invoiceEmail} onChange={(event) => updateInvoice("invoiceEmail", event.target.value)} /></label>
              </div>
              <p className="wm-profile-hint">Deine Angaben werden für die Erstellung von Rechnungsdokumenten verwendet.</p>
            </section>
            <section className="wm-profile-section">
              <div className="wm-section-heading"><h2><ReceiptText size={17} aria-hidden="true" />Bankverbindung</h2></div>
              <div className="wm-profile-data-grid">
                <label>Kontoinhaber<input value={invoice.accountHolder} onChange={(event) => updateInvoice("accountHolder", event.target.value)} /></label>
                <label>IBAN<input value={invoice.iban} onChange={(event) => updateInvoice("iban", event.target.value)} autoComplete="off" /></label>
              </div>
            </section>
            <div className="wm-profile-actions">
              <button className="wm-button wm-button-secondary" type="button" onClick={cancelInvoiceEdit}>Abbrechen</button>
              <button className="wm-button wm-button-primary" type="submit">Speichern</button>
            </div>
          </form>
        )}

        {tab === "produktkatalog" && (
          <div className="wm-profile-content wm-catalog-content">
            <section className="wm-profile-section wm-catalog-upload" aria-labelledby="catalog-upload-heading" aria-busy={catalogUpload.busy}>
              <div className="wm-section-heading"><h2 id="catalog-upload-heading">Produktkatalog (CSV)</h2></div>
              <p className="wm-profile-hint">{catalogUpload.articleCount === null ? "Katalogstatus noch nicht verfügbar."
                : catalogUpload.articleCount === 0 ? "Noch kein Produktkatalog vorhanden."
                : `${catalogUpload.standardCatalog ? "Hager-Standardkatalog" : "Eigener Katalog"}: ${catalogUpload.articleCount.toLocaleString("de-DE")} Artikel.`}</p>
              <p>UTF-8 mit Semikolon. Pflichtspalten: <code>articleNumber</code>, <code>name</code>, <code>unit</code> und <code>price</code>.
                Alle vier Werte müssen ausgefüllt sein. Einzelpreise pro Einheit mit Punkt oder Komma, ohne Tausendertrennzeichen.</p>
              <details>
                <summary>Weitere Formatregeln und Preisangaben</summary>
                <p>Optional: manufacturer, description, category und currency (Standard EUR). Maximal 18 Vor- und 12 Nachkommastellen, keine negativen Preise. Artikelnummern müssen eindeutig sein.</p>
                <p>Texte mit Semikolon oder Zeilenumbruch in doppelte Anführungszeichen setzen; enthaltene Anführungszeichen verdoppeln.</p>
              </details>
              <p><a href="/catalog-example.csv" download>Beispiel-CSV herunterladen</a></p>
              <p role="note">{catalogUpload.articleCount === 0 ? "Der erfolgreiche Import aktiviert deinen neuen Katalog."
                : "Ein erfolgreicher Import ersetzt deinen bisherigen Katalog vollständig."} Bei Fehlern bleibt der bisherige Katalog erhalten.
                Bereits gespeicherte Angebotspositionen und Preise bleiben unverändert.</p>
              <label className="wm-upload-field">
                <input type="file" accept=".csv,text/csv" disabled={catalogUpload.busy} onChange={(event) => catalogUpload.chooseFile(event.target.files?.[0] ?? null)} />
                <span>{catalogUpload.file?.name || "CSV-Datei auswählen (unter 10 MB)"}</span>
              </label>
              <label>
                Preisbasis der CSV
                <ProfileSelect
                  value={catalogUpload.priceBasis}
                  onChange={value => catalogUpload.setPriceBasis(value === "NET" || value === "GROSS" ? value : "")}
                  options={[["NET", "Netto"], ["GROSS", "Brutto"]]}
                  label="Preisbasisauswahl"
                  placeholder="Bitte auswählen"
                  disabled={catalogUpload.busy}
                />
              </label>
              {catalogUpload.priceBasis === "GROSS" && (
                <label>
                  Umsatzsteuersatz der CSV in %
                  <input inputMode="decimal" value={catalogUpload.taxRate} disabled={catalogUpload.busy}
                    onChange={(event) => catalogUpload.setTaxRate(event.target.value)} />
                </label>
              )}
              <button className="wm-button wm-button-primary" type="button" disabled={
                !catalogUpload.file || !catalogUpload.priceBasis || catalogUpload.busy ||
                (catalogUpload.priceBasis === "GROSS" && !catalogUpload.taxRate.trim())
              } onClick={() => void catalogUpload.upload()}>
                {catalogUpload.busy ? "Katalog wird importiert …" : "Katalog hochladen"}
              </button>
              {catalogUpload.busy && <p role="status">Die Datei wird geprüft und importiert. Dein bisheriger Katalog bleibt bis zum Abschluss verfügbar.</p>}
              {catalogUpload.notice && <p className="wm-dashboard-feedback wm-dashboard-success" role="status">{catalogUpload.notice}</p>}
              {catalogUpload.error && <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">{catalogUpload.error}</p>}
            </section>
          </div>
        )}

        {tab === "abo" && (
          <div className="wm-profile-content wm-subscription-content">
            <p className="wm-profile-intro">Wähle dein passendes Modell aus.</p>
            <div className="wm-plan-grid">
              {plans.map((plan) => (
                <article className={`wm-plan-card ${selectedPlan === plan.id ? "is-selected" : ""}`} key={plan.id}>
                  <p>{plan.label}</p>
                  <h3>{plan.offers}<span> Angebote / Monat</span></h3>
                  <small>{plan.description}</small>
                  <div className="wm-plan-price"><strong>{plan.price} €</strong><span>pro Monat</span></div>
                  <button type="button" className={selectedPlan === plan.id ? "is-selected" : ""} onClick={() => setSelectedPlan(plan.id)}>
                    {selectedPlan === plan.id ? <><Check size={14} aria-hidden="true" /> Dein Tarif</> : "Tarif wählen"}
                  </button>
                </article>
              ))}
            </div>
            <p className="wm-profile-hint">Unser Enterprise-Modell gibt es nur auf Anfrage. <a href="mailto:kontakt@werkmundo.de">Klicke hier.</a></p>
            <div className="wm-profile-actions">
              <button className="wm-button wm-button-secondary" type="button" onClick={cancelPlanEdit}>Abbrechen</button>
              <button className="wm-button wm-button-primary" type="button" onClick={savePlan}>Speichern</button>
            </div>
          </div>
        )}
      </section>
    </div>
  );
}

function ProfileDatum({ label, value }: { label: string; value: string }) {
  return <div><dt>{label}</dt><dd>{value || "Noch nicht hinterlegt"}</dd></div>;
}

function EmployeeEditor({
  company,
  setCompany,
  onClose,
}: {
  company: CompanySetupForm;
  setCompany: Dispatch<SetStateAction<CompanySetupForm>>;
  onClose: () => void;
}) {
  const updateEmployee = (index: number, update: Partial<Employee>) => {
    setCompany((current) => {
      const employees = current.employees.map((employee, employeeIndex) =>
        employeeIndex === index ? { ...employee, ...update } : employee,
      );
      const changedEmployee = employees[index];
      if (
        index === employees.length - 1 &&
        changedEmployee.group.trim() &&
        changedEmployee.hourlyRate.trim()
      ) {
        employees.push({ group: "", hourlyRate: "" });
      }
      return { ...current, employees };
    });
  };

  const removeEmployee = (index: number) => {
    setCompany((current) => {
      const employees = current.employees.filter((_, employeeIndex) => employeeIndex !== index);
      const lastEmployee = employees[employees.length - 1];
      if (!lastEmployee || lastEmployee.group.trim() || lastEmployee.hourlyRate.trim()) {
        employees.push({ group: "", hourlyRate: "" });
      }
      return { ...current, employees };
    });
  };

  return (
    <section className="wm-profile-section">
      <div className="wm-section-heading">
        <h2><UsersRound size={17} aria-hidden="true" />Deine Mitarbeiter</h2>
        <button className="wm-add-button" type="button" onClick={onClose} aria-expanded={true} aria-label="Mitarbeiterbearbeitung schließen" title="Ungespeicherte Änderungen verwerfen und schließen"><Minus size={19} /></button>
      </div>
      <div className="wm-profile-data-grid">
        {company.employees.map((employee, index) => {
          const hasEmployeeData = Boolean(employee.group.trim() || employee.hourlyRate.trim());
          return (
            <div className="wm-employee-edit-row" key={`employee-${index}`}>
              <label>
                Mitarbeitergruppe
                <ProfileSelect value={employee.group} onChange={value => updateEmployee(index, { group: value })} label="Mitarbeitergruppe" options={[["", "Gruppe auswählen"], ["Geselle", "Geselle"], ["Meister", "Meister"], ["Helfer", "Helfer"], ["Auszubildende", "Auszubildende"]]} />
              </label>
              <label>
                Verrechnungssatz netto
                <input
                  inputMode="decimal"
                  placeholder="z. B. 75,00"
                  value={employee.hourlyRate}
                  onChange={(event) => updateEmployee(index, { hourlyRate: event.target.value })}
                />
              </label>
              {hasEmployeeData ? (
                <button
                  className="wm-employee-remove"
                  type="button"
                  onClick={() => removeEmployee(index)}
                  aria-label={`Mitarbeitergruppe ${employee.group || index + 1} entfernen`}
                >
                  <Trash2 size={16} aria-hidden="true" />
                </button>
              ) : <span aria-hidden="true" />}
            </div>
          );
        })}
      </div>
    </section>
  );
}
