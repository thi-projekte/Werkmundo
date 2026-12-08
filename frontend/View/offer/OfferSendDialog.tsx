import { useEffect, useRef, useState } from "react";
import { FileText, Mail } from "lucide-react";

type OfferSendDialogProps = {
  customerName?: string;
  customerEmail?: string;
  offerNumber?: string | null;
  sending: boolean;
  resend?: boolean;
  canReplaceOriginal?: boolean;
  error: string;
  blockedReason?: string;
  onClose: () => void;
  onSend: (replaceOriginal: boolean) => void;
};

export default function OfferSendDialog({
  customerName,
  customerEmail,
  offerNumber,
  sending,
  resend = false,
  canReplaceOriginal = false,
  error,
  blockedReason,
  onClose,
  onSend,
}: OfferSendDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const [replaceOriginal, setReplaceOriginal] = useState(false);

  useEffect(() => {
    const dialog = dialogRef.current;
    dialog?.showModal();
    return () => dialog?.close();
  }, []);

  return (
    <dialog
      ref={dialogRef}
      className="wm-offer-mail-dialog"
      aria-labelledby="wm-offer-mail-title"
      onCancel={(event) => {
        event.preventDefault();
        if (!sending) onClose();
      }}
    >
      <div className="wm-offer-mail-heading">
        <Mail size={22} aria-hidden="true" />
        <h2 id="wm-offer-mail-title">Angebot per E-Mail versenden</h2>
      </div>

      <dl className="wm-offer-mail-details">
        <div>
          <dt>Empfänger</dt>
          {customerName && <dd>{customerName}</dd>}
          <dd>{customerEmail || "Keine E-Mail-Adresse hinterlegt"}</dd>
        </div>
        <div>
          <dt>Anhang</dt>
          <dd>
            <FileText size={16} aria-hidden="true" />
            {offerNumber ? `Angebot ${offerNumber}.pdf` : "Angebots-PDF"}
          </dd>
        </div>
      </dl>

      {canReplaceOriginal && (
        <label>
          <input
            type="checkbox"
            checked={replaceOriginal}
            disabled={sending}
            onChange={(event) => setReplaceOriginal(event.target.checked)}
          />
          {" "}Ursprungsangebot ersetzen
        </label>
      )}

      {blockedReason && <p role="status">{blockedReason}</p>}
      {error && <p className="wm-dashboard-error" role="alert">{error}</p>}

      <div className="wm-offer-mail-actions">
        <button
          className="wm-button wm-button-secondary"
          type="button"
          disabled={sending}
          onClick={onClose}
          autoFocus
        >
          Abbrechen
        </button>
        <button
          className="wm-button wm-button-primary"
          type="button"
          disabled={sending || Boolean(blockedReason)}
          onClick={() => onSend(canReplaceOriginal && replaceOriginal)}
        >
          {sending ? "Wird gesendet …" : resend ? "Erneut versenden" : "E-Mail senden"}
        </button>
      </div>
    </dialog>
  );
}