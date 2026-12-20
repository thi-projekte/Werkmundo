import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import { Check, ChevronDown, FileText, UserRound } from "lucide-react";
import type { CustomerProfile } from "../../../infrastructure/api/userApi";

/** Wert der Auswahl: Kunden-ID, "draft" (ohne Kunde) oder null (nichts gewählt). */
export type CustomerPickerValue = number | "draft" | null;

type Option =
  | { kind: "draft" }
  | { kind: "customer"; customer: CustomerProfile };

type Props = {
  id: string;
  customers: CustomerProfile[];
  loading: boolean;
  value: CustomerPickerValue;
  invalid: boolean;
  onChange: (value: CustomerPickerValue) => void;
};

const personName = (c: CustomerProfile) =>
  [c.firstName, c.lastName].filter(Boolean).join(" ").trim();

const customerName = (c: CustomerProfile) => c.companyName?.trim() || personName(c) || c.email;

const initials = (c: CustomerProfile) => {
  const parts = [c.firstName, c.lastName].filter(Boolean) as string[];
  const source = parts.length > 0 ? parts : [c.companyName || c.email || "?"];
  return source
    .slice(0, 2)
    .map((p) => p.trim().charAt(0).toUpperCase())
    .join("");
};

const subline = (c: CustomerProfile) => {
  const sub = c.companyName?.trim() ? personName(c) || c.email : c.email;
  return sub && sub !== customerName(c) ? sub : "";
};

export const CustomerPicker = ({ id, customers, loading, value, invalid, onChange }: Props) => {
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(0);
  const rootRef = useRef<HTMLDivElement>(null);
  const listId = useId();

  const options: Option[] = [
    { kind: "draft" },
    ...customers.map((customer) => ({ kind: "customer" as const, customer })),
  ];
  const optionValue = (o: Option): CustomerPickerValue =>
    o.kind === "draft" ? "draft" : o.customer.id;
  const selectedIndex = options.findIndex((o) => optionValue(o) === value);
  const selected = selectedIndex >= 0 ? options[selectedIndex] : null;

  useEffect(() => {
    if (!open) return;
    const close = (event: Event) => {
      if (!rootRef.current?.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener("pointerdown", close, true);
    document.addEventListener("focusin", close);
    return () => {
      document.removeEventListener("pointerdown", close, true);
      document.removeEventListener("focusin", close);
    };
  }, [open]);

  const openList = () => {
    setActive(selectedIndex >= 0 ? selectedIndex : 0);
    setOpen(true);
  };

  const choose = (o: Option) => {
    onChange(optionValue(o));
    setOpen(false);
  };

  const onKeyDown = (event: KeyboardEvent<HTMLButtonElement>) => {
    if (!open) {
      if (["ArrowDown", "ArrowUp", "Enter", " "].includes(event.key)) {
        event.preventDefault();
        openList();
      }
      return;
    }
    if (event.key === "Escape" || event.key === "Tab") {
      if (event.key === "Escape") event.preventDefault();
      setOpen(false);
    } else if (event.key === "ArrowDown") {
      event.preventDefault();
      setActive((i) => Math.min(i + 1, options.length - 1));
    } else if (event.key === "ArrowUp") {
      event.preventDefault();
      setActive((i) => Math.max(i - 1, 0));
    } else if (event.key === "Enter" || event.key === " ") {
      event.preventDefault();
      choose(options[active]);
    }
  };

  const renderContent = (o: Option) =>
    o.kind === "draft" ? (
      <>
        <span className="wm-cp-avatar is-draft" aria-hidden="true">
          <FileText size={16} />
        </span>
        <span className="wm-cp-text">
          <span className="wm-cp-name">Ohne Kunde als Entwurf speichern</span>
          <span className="wm-cp-sub">Kunde später zuordnen</span>
        </span>
      </>
    ) : (
      <>
        <span className="wm-cp-avatar" aria-hidden="true">
          {initials(o.customer)}
        </span>
        <span className="wm-cp-text">
          <span className="wm-cp-name">{customerName(o.customer)}</span>
          {subline(o.customer) && <span className="wm-cp-sub">{subline(o.customer)}</span>}
        </span>
      </>
    );

  return (
    <div ref={rootRef} className={`wm-cp${open ? " is-open" : ""}`}>
      <button
        id={id}
        type="button"
        className={`wm-cp-trigger${selected ? " has-value" : ""}`}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={listId}
        aria-invalid={invalid}
        aria-activedescendant={open ? `${listId}-${active}` : undefined}
        onClick={(event) => { event.currentTarget.focus(); open ? setOpen(false) : openList(); }}
        onKeyDown={onKeyDown}
      >
        {selected ? (
          renderContent(selected)
        ) : (
          <>
            <span className="wm-cp-avatar is-empty" aria-hidden="true">
              <UserRound size={16} />
            </span>
            <span className="wm-cp-placeholder">
              {loading ? "Kunden werden geladen …" : "Kunde auswählen"}
            </span>
          </>
        )}
        <ChevronDown className="wm-cp-chevron" size={18} aria-hidden="true" />
      </button>

      {open && (
        <ul id={listId} className="wm-cp-list" role="listbox" aria-labelledby={id}>
          {options.map((o, index) => {
            const isSelected = index === selectedIndex;
            return (
              <li key={o.kind === "draft" ? "draft" : o.customer.id} role="presentation">
                {index === 1 && <div className="wm-cp-group">Deine Kunden</div>}
                <div
                  id={`${listId}-${index}`}
                  role="option"
                  aria-selected={isSelected}
                  className={`wm-cp-option${index === active ? " is-active" : ""}${
                    isSelected ? " is-selected" : ""
                  }`}
                  onMouseEnter={() => setActive(index)}
                  onClick={() => choose(o)}
                >
                  {renderContent(o)}
                  {isSelected && <Check className="wm-cp-check" size={16} aria-hidden="true" />}
                </div>
              </li>
            );
          })}
          {!loading && customers.length === 0 && (
            <li role="presentation" className="wm-cp-empty">
              Noch keine Kunden vorhanden.
            </li>
          )}
        </ul>
      )}
    </div>
  );
};
