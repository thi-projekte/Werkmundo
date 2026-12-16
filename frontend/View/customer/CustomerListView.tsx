import "../dashboard/components/dashboard.css";
import { ProfileSelect } from "../dashboard/components/ProfileSelect";
import { useEffect, useMemo, useState, type FormEvent } from "react";
import { Link, useLocation, useNavigate, useParams } from "react-router-dom";
import { ArrowUpRight, Minus, Plus, Search, UserRound } from "lucide-react";
import {
  createCustomer, getCustomer, getCustomers, updateCustomer,
  type CustomerInput, type CustomerProfile,
} from "../../infrastructure/api/userApi";

const emptyCustomer: CustomerInput = {
  firstName: "", lastName: "", email: "", phoneNumber: "",
  companyName: "", legalForm: "", vatId: "", tradeRegisterNumber: "", state: "", street: "", houseNumber: "", zipCode: "",
  city: "", country: "",
};

type CustomerType = "alle" | "privat" | "unternehmen";
type FormCustomerType = "privat" | "unternehmen";
const legalForms = ["GmbH", "GmbH & Co. KG", "GbR", "OHG", "UG", "KG", "AG", "eG", "PartG"];
const countries = ["Deutschland", "Österreich", "Schweiz", "Belgien", "Dänemark", "Frankreich", "Italien", "Luxemburg", "Niederlande", "Polen", "Tschechien", "Liechtenstein"];
const regions: Record<string, string[]> = {
  Deutschland: ["Baden-Württemberg", "Bayern", "Berlin", "Brandenburg", "Bremen", "Hamburg", "Hessen", "Mecklenburg-Vorpommern", "Niedersachsen", "Nordrhein-Westfalen", "Rheinland-Pfalz", "Saarland", "Sachsen", "Sachsen-Anhalt", "Schleswig-Holstein", "Thüringen"],
  Österreich: ["Burgenland", "Kärnten", "Niederösterreich", "Oberösterreich", "Salzburg", "Steiermark", "Tirol", "Vorarlberg", "Wien"],
  Schweiz: ["Aargau", "Appenzell Ausserrhoden", "Appenzell Innerrhoden", "Basel-Landschaft", "Basel-Stadt", "Bern", "Freiburg", "Genf", "Glarus", "Graubünden", "Jura", "Luzern", "Neuenburg", "Nidwalden", "Obwalden", "Schaffhausen", "Schwyz", "Solothurn", "St. Gallen", "Tessin", "Thurgau", "Uri", "Waadt", "Wallis", "Zug", "Zürich"],
};
function selectOptions(values: string[], current: string, placeholder: string): [string, string][] {
  return [["", placeholder], ...Array.from(new Set([...values, ...(current ? [current] : [])])).map((value): [string, string] => [value, value])];
}

type PhoneType = "alle" | "mit" | "ohne";
type AddressType = "alle" | "vollstaendig" | "unvollstaendig";

function customerName(customer: CustomerProfile) {
  return customer.companyName?.trim() || [customer.firstName, customer.lastName].filter(Boolean).join(" ") || customer.email;
}

function norm(value?: string | null) {
  return (value ?? "").trim().toLocaleLowerCase("de");
}

function hasFullAddress(customer: CustomerProfile) {
  return Boolean(norm(customer.street) && norm(customer.houseNumber) && norm(customer.zipCode) && norm(customer.city));
}

export function CustomerListView() {
  const { customerId } = useParams();
  const location = useLocation();
  const navigate = useNavigate();
  const isCreating = location.pathname.endsWith("/neu");
  const isEditing = customerId !== undefined;
  const showForm = isCreating || isEditing;
  const [customers, setCustomers] = useState<CustomerProfile[]>([]);
  const [form, setForm] = useState<CustomerInput>(emptyCustomer);
  const [formType, setFormType] = useState<FormCustomerType>("privat");
  const [search, setSearch] = useState("");
  const [loading, setLoading] = useState(true);
  const [formLoading, setFormLoading] = useState(isEditing);
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [filtersOpen, setFiltersOpen] = useState(false);
  const [customerType, setCustomerType] = useState<CustomerType>("alle");
  const [cityFilter, setCityFilter] = useState("");
  const [legalFormFilter, setLegalFormFilter] = useState("");
  const [phoneFilter, setPhoneFilter] = useState<PhoneType>("alle");
  const [addressFilter, setAddressFilter] = useState<AddressType>("alle");

  useEffect(() => {
    let active = true;
    void getCustomers()
      .then((result) => { if (active) setCustomers(result); })
      .catch((loadError: unknown) => {
        if (active) setError(loadError instanceof Error
          ? `Kunden konnten nicht geladen werden: ${loadError.message}`
          : "Kunden konnten nicht geladen werden.");
      })
      .finally(() => { if (active) setLoading(false); });
    return () => { active = false; };
  }, []);

  useEffect(() => {
    if (!customerId) {
      setForm(emptyCustomer);
      setFormType("privat");
      setFormLoading(false);
      return;
    }
    const id = Number(customerId);
    if (!Number.isSafeInteger(id) || id < 1) {
      setError("Die Kunden-ID ist ungültig.");
      setFormLoading(false);
      return;
    }
    let active = true;
    setFormLoading(true);
    void getCustomer(id)
      .then((customer) => { if (active) { setForm(customer); setFormType(customer.companyName?.trim() ? "unternehmen" : "privat"); } })
      .catch((loadError: unknown) => {
        if (active) setError(loadError instanceof Error
          ? `Kundendaten konnten nicht geladen werden: ${loadError.message}`
          : "Kundendaten konnten nicht geladen werden.");
      })
      .finally(() => { if (active) setFormLoading(false); });
    return () => { active = false; };
  }, [customerId]);

  const cities = useMemo(() => [...new Set(customers.map((c) => c.city?.trim() ?? "").filter(Boolean))]
    .sort((a, b) => a.localeCompare(b, "de")), [customers]);
  const availableLegalForms = useMemo(() => Array.from(new Set([...legalForms, ...customers.filter(c => norm(c.companyName)).map(c => c.legalForm?.trim() ?? "").filter(Boolean)])), [customers]);
  const activeFilters = [customerType !== "alle", customerType === "unternehmen" && Boolean(legalFormFilter), Boolean(cityFilter), phoneFilter !== "alle", addressFilter !== "alle"]
    .filter(Boolean).length;

  const filteredCustomers = useMemo(() => {
    const query = norm(search).replace(/\s+/g, " ");
    return customers.filter((customer) => {
      if (query && !norm([
        customer.firstName, customer.lastName, customer.email, customer.phoneNumber,
        customer.companyName, customer.legalForm, customer.vatId, customer.tradeRegisterNumber,
        customer.street, customer.houseNumber, customer.zipCode, customer.city, customer.state, customer.country,
      ].filter(Boolean).join(" ")).replace(/\s+/g, " ").includes(query)) return false;
      const business = Boolean(norm(customer.companyName));
      if (customerType === "unternehmen" && !business) return false;
      if (customerType === "privat" && business) return false;
      if (customerType === "unternehmen" && legalFormFilter && norm(customer.legalForm) !== norm(legalFormFilter)) return false;
      if (cityFilter && norm(customer.city) !== norm(cityFilter)) return false;
      const hasPhone = Boolean(norm(customer.phoneNumber));
      if (phoneFilter === "mit" && !hasPhone) return false;
      if (phoneFilter === "ohne" && hasPhone) return false;
      const fullAddress = hasFullAddress(customer);
      if (addressFilter === "vollstaendig" && !fullAddress) return false;
      if (addressFilter === "unvollstaendig" && fullAddress) return false;
      return true;
    });
  }, [customers, search, customerType, legalFormFilter, cityFilter, phoneFilter, addressFilter]);

  const resetFilters = () => {
    setCustomerType("alle"); setLegalFormFilter(""); setCityFilter(""); setPhoneFilter("alle"); setAddressFilter("alle");
  };

  const updateField = (field: keyof CustomerInput, value: string) => {
    setForm((current) => ({ ...current, [field]: value }));
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const business = formType === "unternehmen";
    if (business ? !form.companyName?.trim() : !form.firstName?.trim() || !form.lastName?.trim()) {
      setError(business ? "Bitte gib einen Firmennamen ein." : "Bitte gib Vor- und Nachnamen ein.");
      return;
    }
    if (business && !form.legalForm?.trim()) {
      setError("Bitte wähle eine Rechtsform aus.");
      return;
    }
    if (!form.street?.trim() || !form.houseNumber?.trim() || !form.zipCode?.trim() || !form.city?.trim()) {
      setError("Bitte gib Straße, Hausnummer, Postleitzahl und Ort ein.");
      return;
    }
    const payload: CustomerInput = { ...form, companyName: business ? form.companyName!.trim() : "", legalForm: business ? form.legalForm?.trim() ?? "" : "", vatId: business ? form.vatId?.trim() ?? "" : "", tradeRegisterNumber: business ? form.tradeRegisterNumber?.trim() ?? "" : "", firstName: form.firstName?.trim() ?? "", lastName: form.lastName?.trim() ?? "", email: form.email.trim(), street: form.street!.trim(), houseNumber: form.houseNumber!.trim(), zipCode: form.zipCode!.trim(), city: form.city!.trim() };
    setSaving(true);
    setError(null);
    try {
      const saved = isEditing
        ? await updateCustomer(Number(customerId), payload)
        : await createCustomer(payload);
      navigate(`/kunden/${saved.id}`);
    } catch (saveError: unknown) {
      setError(saveError instanceof Error
        ? `Kunde konnte nicht gespeichert werden: ${saveError.message}`
        : "Kunde konnte nicht gespeichert werden.");
    } finally {
      setSaving(false);
    }
  };

  return (
    <div className="dashboard-page wm-dashboard wm-crm-page">
      <header className="wm-dashboard-heading">
        <div>
          <h1>Deine <span>Kunden</span></h1>
          <p className="wm-dashboard-description">Verwalte deine Kundendaten und behalte alles im Blick.</p>
        </div>
      </header>

      {showForm && (
        <form className="wm-crm-form-panel" onSubmit={submit}>
          <div className="wm-section-heading">
            <h2><UserRound size={18} aria-hidden="true" />{isEditing ? "Kundendaten bearbeiten" : "Deine Kunden"}</h2>
            <Link className="wm-add-button" to="/kunden" aria-label="Formular schließen" title="Formular schließen">
              <Minus size={19} aria-hidden="true" />
            </Link>
          </div>
          {formLoading ? (
            <p className="wm-dashboard-feedback">Kundendaten werden geladen …</p>
          ) : (
            <>
              <div className="wm-document-tabs wm-customer-type-toggle" role="group" aria-label="Kundentyp">
                <button type="button" className={formType === "privat" ? "is-active" : ""} aria-pressed={formType === "privat"} onClick={() => setFormType("privat")}>Privatkunde</button>
                <button type="button" className={formType === "unternehmen" ? "is-active" : ""} aria-pressed={formType === "unternehmen"} onClick={() => setFormType("unternehmen")}>Unternehmenskunde</button>
              </div>
              <div className="wm-crm-form-grid">
                {formType === "unternehmen" && <label className="wm-customer-company-field">Firmenname*<input required value={form.companyName ?? ""} onChange={(event) => updateField("companyName", event.target.value)} autoComplete="organization" placeholder="z. B. Musterbau" /></label>}
                {formType === "unternehmen" && <>
                  <label>Rechtsform*<ProfileSelect required value={form.legalForm ?? ""} onChange={(value) => updateField("legalForm", value)} options={selectOptions(legalForms, form.legalForm ?? "", "Bitte auswählen").filter(([value]) => value !== "")} placeholder="Bitte auswählen" typeahead label="Rechtsform" /></label>
                  <label>USt-IdNr.<input value={form.vatId ?? ""} onChange={(event) => updateField("vatId", event.target.value)} placeholder="z. B. DE123456789" /></label>
                  <label className="wm-customer-company-field">Handelsregister<input value={form.tradeRegisterNumber ?? ""} onChange={(event) => updateField("tradeRegisterNumber", event.target.value)} placeholder="z. B. HRB 5674" /></label>
                </>}
                <label>{formType === "unternehmen" ? "Ansprechpartner – Vorname (optional)" : "Vorname*"}<input required={formType === "privat"} value={form.firstName ?? ""} onChange={(event) => updateField("firstName", event.target.value)} autoComplete="given-name" /></label>
                <label>{formType === "unternehmen" ? "Ansprechpartner – Nachname (optional)" : "Nachname*"}<input required={formType === "privat"} value={form.lastName ?? ""} onChange={(event) => updateField("lastName", event.target.value)} autoComplete="family-name" /></label>
                <label>E-Mail-Adresse*<input required type="email" value={form.email} onChange={(event) => updateField("email", event.target.value)} autoComplete="email" /></label>
                <label>Telefonnummer<input type="tel" value={form.phoneNumber ?? ""} onChange={(event) => updateField("phoneNumber", event.target.value)} autoComplete="tel" /></label>
                <label>Straße*<input required value={form.street ?? ""} onChange={(event) => updateField("street", event.target.value)} autoComplete="address-line1" /></label>
                <label>Hausnummer*<input required value={form.houseNumber ?? ""} onChange={(event) => updateField("houseNumber", event.target.value)} /></label>
                <label>Postleitzahl*<input required value={form.zipCode ?? ""} onChange={(event) => updateField("zipCode", event.target.value)} autoComplete="postal-code" /></label>
                <label>Ort*<input required value={form.city ?? ""} onChange={(event) => updateField("city", event.target.value)} autoComplete="address-level2" /></label>
                <label>Land<ProfileSelect value={form.country ?? ""} onChange={(value) => setForm(current => ({ ...current, country: value, state: "" }))} options={selectOptions(countries, form.country ?? "", "Land auswählen").filter(([value]) => value !== "")} placeholder="Land auswählen" typeahead label="Land" /></label>
                {regions[form.country ?? ""] ? <label>Bundesland / Kanton<ProfileSelect value={form.state ?? ""} onChange={(value) => updateField("state", value)} options={selectOptions(regions[form.country ?? ""], form.state ?? "", "Bitte auswählen")} label="Bundesland / Kanton" /></label> : <label>Region<input value={form.state ?? ""} onChange={(event) => updateField("state", event.target.value)} autoComplete="address-level1" /></label>}
              </div>
              <div className="wm-crm-form-actions">
                <button className="wm-button wm-button-secondary" type="button" onClick={() => navigate(isEditing ? `/kunden/${customerId}` : "/kunden")}>Abbrechen</button>
                <button className="wm-button wm-button-primary" type="submit" disabled={saving || formLoading}>
                  {saving ? "Wird gespeichert …" : isEditing ? "Kunde speichern" : "Kunde anlegen"}
                </button>
              </div>
            </>
          )}
        </form>
      )}

      <section className="wm-list-panel wm-customer-list-panel" aria-label="Kundenliste">
        <div className="wm-customer-list-toolbar">
          <div className="wm-customer-list-label">
            <span className="wm-list-icon"><UserRound size={17} aria-hidden="true" /></span>
            <span><strong>Deine Kunden</strong><small>Lege hier neue Kunden an.</small></span>
          </div>
          {!showForm && (
            <Link className="wm-add-button" to="/kunden/neu" aria-label="Kunden hinzufügen">
              <Plus size={19} aria-hidden="true" />
            </Link>
          )}
        </div>

        <div className="wm-document-toolbar">
          <label className="wm-search-field">
            <Search size={16} aria-hidden="true" />
            <input value={search} onChange={(event) => setSearch(event.target.value)}
              placeholder="Suche nach Kunden, Firmen, USt-IdNr. oder Adresse" />
          </label>
          <button type="button" className="wm-filter-label wm-customer-filter-trigger"
            aria-expanded={filtersOpen} aria-controls="wm-customer-filters"
            onClick={() => setFiltersOpen((current) => !current)}>
            Filter{activeFilters > 0 ? ` (${activeFilters})` : ""}
          </button>
        </div>

        {filtersOpen && (
          <div className="wm-customer-filter-panel" id="wm-customer-filters">
            <div className="wm-customer-filter-grid">
              <label>Kundentyp
                <ProfileSelect value={customerType} onChange={value => { setCustomerType(value as CustomerType); setLegalFormFilter(""); }} typeahead label="Kundentyp" options={[["alle", "Alle Kunden"], ["privat", "Privatkunden"], ["unternehmen", "Unternehmenskunden"]]} />
              </label>
              <label>Ort
                <ProfileSelect value={cityFilter} onChange={value => setCityFilter(value)} typeahead label="Ort" options={[["", "Alle Orte"], ...cities.map((city): [string, string] => [city, city])]} />
              </label>
              {customerType === "unternehmen" && (
                <label>Rechtsform
                  <ProfileSelect value={legalFormFilter} onChange={setLegalFormFilter} typeahead label="Rechtsform" options={[["", "Alle Rechtsformen"], ...availableLegalForms.map((value): [string, string] => [value, value])]} />
                </label>
              )}
              <label>Telefonnummer
                <ProfileSelect value={phoneFilter} onChange={value => setPhoneFilter(value as PhoneType)} typeahead label="Telefonnummer" options={[["alle", "Alle"], ["mit", "Mit Telefonnummer"], ["ohne", "Ohne Telefonnummer"]]} />
              </label>
              <label>Adresse
                <ProfileSelect value={addressFilter} onChange={value => setAddressFilter(value as AddressType)} typeahead label="Adresse" options={[["alle", "Alle"], ["vollstaendig", "Vollständig (Straße, Nr., PLZ, Ort)"], ["unvollstaendig", "Unvollständig"]]} />
              </label>
            </div>
            <div className="wm-customer-filter-footer">
              <span>{filteredCustomers.length} von {customers.length} Kunden</span>
              <button type="button" className="wm-customer-filter-reset" onClick={resetFilters}
                disabled={activeFilters === 0}>Filter zurücksetzen</button>
            </div>
          </div>
        )}

        {error && <p className="wm-dashboard-feedback wm-dashboard-error" role="alert">{error}</p>}
        {loading ? (
          <p className="wm-dashboard-feedback">Kunden werden geladen …</p>
        ) : error ? null : filteredCustomers.length ? (
          <ul className="wm-customer-items">
            {filteredCustomers.map((customer) => (
              <li key={customer.id}>
                <Link to={`/kunden/${customer.id}`}>
                  <span>
                    <strong>{customerName(customer)}</strong>
                    <small>{norm(customer.companyName) ? "Unternehmenskunde" : "Privatkunde"}</small>
                    <small>{[customer.street, customer.city].filter(Boolean).join(", ") || customer.companyName || "Keine Adresse hinterlegt"}</small>
                    <small>{customer.email}{customer.phoneNumber ? ` · ${customer.phoneNumber}` : ""}</small>
                  </span>
                  <span className="wm-customer-arrow"><ArrowUpRight size={17} aria-hidden="true" /></span>
                </Link>
              </li>
            ))}
          </ul>
        ) : (
          <p className="wm-empty-state">
            {search.trim() || activeFilters > 0
              ? "Keine passenden Kunden gefunden. Passe die Suche oder Filter an."
              : "Noch keine Kunden vorhanden. Lege deinen ersten Kunden an."}
          </p>
        )}
      </section>
    </div>
  );
}
