import { useEffect, useId, useRef } from "react";

type ConfirmationDialogProps = {
  title: string;
  description: string;
  confirmLabel: string;
  onCancel?: () => void;
  onConfirm: () => void;
};

export default function ConfirmationDialog({
  title,
  description,
  confirmLabel,
  onCancel,
  onConfirm,
}: ConfirmationDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descriptionId = useId();

  useEffect(() => {
    const dialog = dialogRef.current;
    dialog?.showModal();
    return () => dialog?.close();
  }, []);

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      aria-describedby={descriptionId}
      onCancel={(event) => {
        event.preventDefault();
        (onCancel ?? onConfirm)();
      }}
      style={{
        margin: "auto",
        width: "min(28rem, calc(100vw - 2rem))",
        padding: "1.5rem",
        border: "1px solid #d5d4d8",
        borderRadius: "12px",
        color: "#291741",
      }}
    >
      <h2 id={titleId}>{title}</h2>
      <p id={descriptionId}>{description}</p>
      <div style={{ display: "flex", justifyContent: "flex-end", gap: "0.5rem", marginTop: "1rem" }}>
        {onCancel && <button type="button" className="wm-button wm-button-secondary" onClick={onCancel} autoFocus>
          Abbrechen
        </button>}
        <button type="button" className="wm-button wm-button-primary" onClick={onConfirm} autoFocus={!onCancel}>
          {confirmLabel}
        </button>
      </div>
    </dialog>
  );
}
