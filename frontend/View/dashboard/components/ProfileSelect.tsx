import { useEffect, useId, useRef, useState } from "react";
import { Check, ChevronDown } from "lucide-react";

export function ProfileSelect({ value, onChange, options, label, required = false }: { value: string; onChange: (value: string) => void; options: [string, string][]; label: string; required?: boolean }) {
  const [open, setOpen] = useState(false);
  const id = useId();
  const trigger = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const choose = (next: string) => { onChange(next); setOpen(false); trigger.current?.focus(); };
  useEffect(() => { if (open) (menu.current?.querySelector<HTMLButtonElement>('[aria-selected="true"]') ?? menu.current?.querySelector<HTMLButtonElement>('button'))?.focus(); }, [open]);
  return <span className="wm-custom-select" onBlur={event => { if (!event.currentTarget.contains(event.relatedTarget)) setOpen(false); }} onKeyDown={event => {
    if (event.key === "Escape") { event.preventDefault(); setOpen(false); trigger.current?.focus(); }
    if (event.key === "ArrowDown" || event.key === "ArrowUp") { event.preventDefault(); if (!open) { setOpen(true); return; } const buttons = Array.from(menu.current?.querySelectorAll("button") ?? []); const i = buttons.indexOf(document.activeElement as HTMLButtonElement); if (buttons.length) buttons[i < 0 ? (event.key === "ArrowDown" ? 0 : buttons.length - 1) : (i + (event.key === "ArrowDown" ? 1 : -1) + buttons.length) % buttons.length]?.focus(); }
  }}>
    {required && <select className="wm-select-validation" tabIndex={-1} aria-hidden="true" required value={value} onChange={() => {}} onInvalid={() => trigger.current?.focus()}>{options.map(([v, text]) => <option key={v} value={v}>{text}</option>)}</select>}
    <button ref={trigger} className="wm-select-trigger" type="button" aria-label={label + ": " + (options.find(o => o[0] === value)?.[1] ?? "Bitte auswählen")} aria-haspopup="listbox" aria-expanded={open} aria-controls={id} onClick={() => setOpen(v => !v)}><span className="wm-select-value">{options.find(o => o[0] === value)?.[1] ?? "Bitte auswählen"}</span><ChevronDown size={16} aria-hidden="true"/></button>
    {open && <div ref={menu} id={id} className="wm-select-menu" role="listbox" aria-label={label}>{options.map(([v, text]) => <button key={v} type="button" role="option" aria-selected={v === value} onClick={() => choose(v)}><span>{text}</span>{v === value && <Check size={15} aria-hidden="true"/>}</button>)}</div>}
  </span>;
}
