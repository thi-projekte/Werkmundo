import { useEffect, useRef } from "react";
import { FileText, Mail } from "lucide-react";

type OfferSendDialogProps = {
  customerName?: string;
  customerEmail?: string;
  offerNumber?: string | null;
  sending: boolean;
  resend?: boolean;
  canReplaceSourceOffer?: boolean;
  replaceSourceOffer: boolean;
  error: string;
  blockedReason?: string;
  onClose: () => void;
  onSend: () => void;
  onReplaceSourceOfferChange: (replace: boolean) => void;
};

export default function OfferSendDialog({
  customerName,
  customerEmail,
  offerNumber,
  sending,
  resend = false,
  canReplaceSourceOffer = false,
  replaceSourceOffer,
  error,
  blockedReason,
  onClose,
  onSend,
  onReplaceSourceOfferChange,
}: OfferSendDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);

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

      {canReplaceSourceOffer && (
        <div className="wm-offer-replacement-choice">
          <label>
            <input
              type="checkbox"
              checked={replaceSourceOffer}
              disabled={sending}
              onChange={(event) => onReplaceSourceOfferChange(event.target.checked)}
            />
            <span>Offenes Ursprungsangebot ersetzen</span>
          </label>
          <p>
            Nur nach bestätigtem Versand wird das Ursprungsangebot als ersetzt markiert.
            Bei fehlgeschlagenem Versand bleibt es unverändert.
          </p>
        </div>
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
          onClick={onSend}
        >
          {sending ? "Wird gesendet …" : resend ? "Erneut versenden" : "E-Mail senden"}
        </button>
      </div>
    </dialog>
  );
}