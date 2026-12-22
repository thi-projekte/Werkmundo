import { useEffect, useId, useRef, useState } from "react";
import { Check, ChevronDown } from "lucide-react";

type ProfileSelectProps = {
  value: string;
  onChange: (value: string) => void;
  options: [string, string][];
  label: string;
  required?: boolean;
  placeholder?: string;
  triggerLabel?: string;
  typeahead?: boolean;
  onboarding?: boolean;
  disabled?: boolean;
};

export function ProfileSelect({
  value,
  onChange,
  options,
  label,
  required = false,
  placeholder,
  triggerLabel,
  typeahead = false,
  onboarding = false,
  disabled = false,
}: ProfileSelectProps) {
  const visibleOptions = onboarding
    ? options.filter(([v]) => v !== "")
    : options;

  const selectedLabel = options.find(o => o[0] === value)?.[1];

  const isPlaceholder =
    (placeholder !== undefined && !value) ||
    (onboarding && value === "");

  const displayLabel =
    placeholder !== undefined && !value
      ? placeholder
      : selectedLabel ?? "Bitte auswählen";

  const triggerText = triggerLabel ?? displayLabel;

  const [open, setOpen] = useState(false);
  const pendingFocus = useRef<string | null>(null);
  const id = useId();

  const root = useRef<HTMLSpanElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);

  const choose = (next: string) => {
    setOpen(false);
    onChange(next);
    trigger.current?.focus();
  };

  useEffect(() => {
    if (!open) return;

    const buttons = Array.from(
      menu.current?.querySelectorAll<HTMLButtonElement>(
        'button[role="option"]'
      ) ?? []
    );

    const pending = pendingFocus.current;
    pendingFocus.current = null;

    (
      buttons.find(
        button => pending !== null && button.dataset.value === pending
      ) ??
      buttons.find(
        button => button.getAttribute("aria-selected") === "true"
      ) ??
      buttons[0]
    )?.focus();
  }, [open]);

  useEffect(() => {
    if (!open) return;

    const closeOutside = (event: Event) => {
      if (
        event.target instanceof Node &&
        !root.current?.contains(event.target)
      ) {
        setOpen(false);
      }
    };

    document.addEventListener("pointerdown", closeOutside, true);
    document.addEventListener("focusin", closeOutside);

    return () => {
      document.removeEventListener("pointerdown", closeOutside, true);
      document.removeEventListener("focusin", closeOutside);
    };
  }, [open]);

  useEffect(() => {
    if (disabled) setOpen(false);
  }, [disabled]);

  return (
    <span
      ref={root}
      className={`wm-custom-select${open ? " is-open" : ""}`}
      onKeyDown={event => {
        if (disabled) return;

        if (event.key === "Tab" && open) {
          trigger.current?.focus();
          setOpen(false);
          return;
        }

        if (event.key === "Escape") {
          event.preventDefault();
          setOpen(false);
          trigger.current?.focus();
          return;
        }

        if (
          typeahead &&
          /^\p{L}$/u.test(event.key) &&
          !event.ctrlKey &&
          !event.altKey &&
          !event.metaKey &&
          !event.nativeEvent.isComposing
        ) {
          const prefix = event.key
            .normalize("NFC")
            .toLocaleLowerCase("de");

          const match = options.find(
            ([v, text]) =>
              v !== "" &&
              text
                .normalize("NFC")
                .toLocaleLowerCase("de")
                .startsWith(prefix)
          );

          if (match) {
            event.preventDefault();

            if (!open) {
              pendingFocus.current = match[0];
              setOpen(true);
            } else {
              Array.from(
                menu.current?.querySelectorAll<HTMLButtonElement>(
                  'button[role="option"]'
                ) ?? []
              )
                .find(button => button.dataset.value === match[0])
                ?.focus();
            }
          }

          return;
        }

        if (
          event.key === "ArrowDown" ||
          event.key === "ArrowUp"
        ) {
          event.preventDefault();

          if (!open) {
            setOpen(true);
            return;
          }

          const buttons = Array.from(
            menu.current?.querySelectorAll("button") ?? []
          );

          const i = buttons.indexOf(
            document.activeElement as HTMLButtonElement
          );

          if (buttons.length) {
            const nextIndex =
              i < 0
                ? event.key === "ArrowDown"
                  ? 0
                  : buttons.length - 1
                : (
                    i +
                    (event.key === "ArrowDown" ? 1 : -1) +
                    buttons.length
                  ) % buttons.length;

            buttons[nextIndex]?.focus();
          }
        }
      }}
    >
      {required && (
        <input
          type="checkbox"
          className="wm-select-validation"
          tabIndex={-1}
          aria-hidden="true"
          required
          disabled={disabled}
          checked={Boolean(value)}
          onChange={() => {}}
          onClick={event => {
            event.preventDefault();
            event.stopPropagation();
          }}
          onInvalid={() => trigger.current?.focus()}
          ref={element => {
            element?.setCustomValidity(
              value ? "" : "Bitte wähle eine Option aus."
            );
          }}
        />
      )}

      <button
        ref={trigger}
        className="wm-select-trigger"
        type="button"
        aria-label={label + ": " + displayLabel}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? id : undefined}
        disabled={disabled}
        onClick={event => {
          event.preventDefault();
          event.stopPropagation();

          trigger.current?.focus();
          setOpen(previous => !previous);
        }}
      >
        <span
          className={
            isPlaceholder
              ? "wm-select-value wm-select-placeholder"
              : "wm-select-value"
          }
        >
          {triggerText}
        </span>

        <ChevronDown size={16} aria-hidden="true" />
      </button>

      {open && (
        <div
          ref={menu}
          id={id}
          className="wm-select-menu"
          role="listbox"
          aria-label={label}
        >
          {visibleOptions.map(([v, text]) => (
            <button
              key={v}
              data-value={v}
              type="button"
              role="option"
              aria-selected={v === value}
              onClick={event => {
                event.preventDefault();
                event.stopPropagation();

                choose(v);
              }}
            >
              <span>{text}</span>

              {v === value && (
                <Check size={15} aria-hidden="true" />
              )}
            </button>
          ))}
        </div>
      )}
    </span>
  );
}