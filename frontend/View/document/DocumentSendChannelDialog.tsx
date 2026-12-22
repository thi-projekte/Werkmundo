import { useEffect, useId, useRef, useState } from "react";
import { Check, Mail, MessageCircle, Phone } from "lucide-react";

type DocumentSendChannelDialogProps = {
  documentLabel: "Angebot" | "Rechnung";
  preparePdf: () => Promise<File | null>;
  onRelease?: () => Promise<string>;
  loadCustomerLink?: () => Promise<string>;
  senderName?: string;
  onEmail: () => void;
  onClose: () => void;
};

export default function DocumentSendChannelDialog({
  documentLabel,
  preparePdf,
  loadCustomerLink,
  onRelease,
  senderName,
  onEmail,
  onClose,
}: DocumentSendChannelDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const messageRef = useRef<HTMLTextAreaElement>(null);
  const titleId = useId();
  const [externalShare, setExternalShare] = useState(false);
  const [customerLink, setCustomerLink] = useState("");
  const [pending, setPending] = useState(false);
  const [file, setFile] = useState<File | null>(null);
  const [feedback, setFeedback] = useState("");
  const [copied, setCopied] = useState(false);
  const [releaseRequested, setReleaseRequested] = useState(false);
  const [error, setError] = useState("");

  const article = documentLabel === "Angebot" ? "Ihr" : "Ihre";
  const message = [
    "Guten Tag,",
    documentLabel === "Angebot"
      ? "vielen Dank für Ihre Anfrage. Im Anhang finden Sie unser Angebot für die besprochenen Leistungen."
      : "vielen Dank für Ihren Auftrag. Im Anhang finden Sie die Rechnung für die erbrachten Leistungen. Die Zahlungsinformationen entnehmen Sie bitte der Rechnung.",
    customerLink ? `Über diesen Link können Sie unser Angebot ansehen, annehmen oder ablehnen:\n${customerLink}` : "",
    "Falls Sie Rückfragen haben oder etwas mit uns besprechen möchten, melden Sie sich gerne.",
    `Mit freundlichen Grüßen\n${senderName?.trim() || "Ihr Handwerksbetrieb"}`,
  ].filter(Boolean).join("\n\n");
  const fileSharingAvailable = typeof navigator.share === "function"
    && navigator.canShare?.({ files: [new File([], "Dokument.pdf", { type: "application/pdf" })] });

  useEffect(() => {
    const dialog = dialogRef.current;
    dialog?.showModal();
    return () => dialog?.close();
  }, []);

  async function getPdf() {
    if (file) return file;
    const prepared = await preparePdf();
    if (!prepared) throw new Error("Das PDF konnte nicht bereitgestellt werden. Prüfen Sie die Dokumentdaten.");
    setFile(prepared);
    return prepared;
  }

  async function downloadPdf() {
    setPending(true);
    setError("");
    try {
      const pdf = await getPdf();
      const url = URL.createObjectURL(pdf);
      const link = document.createElement("a");
      link.href = url;
      link.download = pdf.name;
      link.click();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "Das PDF konnte nicht geladen werden.");
    } finally {
      setPending(false);
    }
  }

  async function releaseOffer() {
    if (!onRelease || pending) return;
    setPending(true);
    setError("");
    setFeedback("");
    setCopied(false);
    try {
      setCustomerLink(await onRelease());
      setFile(null);
      setReleaseRequested(false);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "Das Angebot konnte nicht freigegeben werden.");
    } finally {
      setPending(false);
    }
  }

  async function openExternalShare() {
    setExternalShare(true);
    if (!loadCustomerLink) return;
    setPending(true);
    try {
      setCustomerLink(await loadCustomerLink());
      setError("");
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "Die PDF-Vorschau konnte nicht freigegeben werden.");
    } finally {
      setPending(false);
    }
  }

  async function copyMessage() {
    setCopied(false);
    setFeedback("");
    try {
      await navigator.clipboard.writeText(message);
      setCopied(true);
    } catch {
      messageRef.current?.focus();
      messageRef.current?.select();
      setFeedback("Der Text ist markiert und kann manuell kopiert werden.");
    }
  }

  async function shareFile() {
    if (pending) return;
    setPending(true);
    setError("");
    try {
      const pdf = await getPdf();
      if (!navigator.canShare?.({ files: [pdf] })) {
        setError("Dieser Browser kann das PDF nicht direkt teilen. Laden Sie es herunter und hängen Sie es in der gewünschten App an.");
        return;
      }
      if (navigator.userActivation && !navigator.userActivation.isActive) {
        setFeedback("Das PDF ist fertig. Klicken Sie erneut auf PDF teilen, um eine App auszuwählen.");
        return;
      }
      setFeedback("");
      await navigator.share({ files: [pdf] });
    } catch (failure) {
      if (!(failure instanceof DOMException && failure.name === "AbortError")) {
        setError("Dateifreigabe fehlgeschlagen. Laden Sie das PDF herunter und hängen Sie es in der gewünschten App an.");
      }
    } finally {
      setPending(false);
    }
  }

  return (
    <dialog
      ref={dialogRef}
      className="wm-offer-mail-dialog"
      aria-labelledby={titleId}
      onCancel={(event) => {
        event.preventDefault();
        if (!pending) onClose();
      }}
    >
      <div className="wm-offer-mail-heading">
        <h2 id={titleId}>
          {externalShare ? "PDF über einen anderen Dienst teilen?" : `Wie möchten Sie ${article} ${documentLabel} versenden?`}
        </h2>
      </div>
      {externalShare ? (
        <>
          {documentLabel === "Rechnung" && <p>Bei einem Rechnungsentwurf wird beim Erstellen des PDFs eine Rechnungsnummer vergeben.</p>}
          {onRelease && !customerLink && (
            <div className="wm-send-message">
              <label>
                <input type="checkbox" checked={releaseRequested} disabled={pending}
                  onChange={(event) => setReleaseRequested(event.target.checked)} />
                {" "}Kundenlink freigeben
              </label>
              {releaseRequested && (
                <div>
                  <p>Nach der Freigabe kann dieses Angebot nicht mehr bearbeitet werden. Der Kunde kann es über den Link annehmen oder ablehnen.</p>
                  <button type="button" className="wm-button wm-button-primary" disabled={pending}
                    onClick={() => void releaseOffer()}>
                    Angebot freigeben
                  </button>
                </div>
              )}
            </div>
          )}
          <label className="wm-send-message">
            Nachricht zum Kopieren
            <textarea ref={messageRef} readOnly rows={8} value={message} />
          </label>
          {customerLink && (
            <p>
              <a href={customerLink} target="_blank" rel="noopener noreferrer">Kundenlink im Browser öffnen</a>
            </p>
          )}
          <button type="button" className="wm-button wm-button-secondary" disabled={pending || Boolean(loadCustomerLink && !customerLink)} onClick={() => void copyMessage()}>
            Nachricht kopieren
            {copied && <Check className="wm-send-copy-check" size={18} aria-label="Nachricht kopiert" />}
          </button>
          {feedback && <p role="status">{feedback}</p>}
          {pending && <p role="status">PDF wird vorbereitet …</p>}
          {error && <p className="wm-dashboard-error" role="alert">{error}</p>}
        </>
      ) : (
        <div className="wm-send-channel-options">
          <button type="button" className="wm-button wm-button-secondary" onClick={onEmail}>
            <Mail size={28} aria-hidden="true" />
            <span>Per E-Mail</span>
          </button>
          <button type="button" className="wm-button wm-button-secondary" onClick={() => void openExternalShare()}>
            <span className="wm-offer-mail-heading" aria-hidden="true">
              <span className="wm-send-whatsapp-icon">
                <MessageCircle size={28} />
                <Phone size={12} />
              </span>
              <Mail size={24} />
            </span>
            <span>PDF über anderen Dienst teilen</span>
          </button>
        </div>
      )}
      <div className={externalShare ? "wm-offer-mail-actions wm-send-pdf-actions" : "wm-offer-mail-actions"}>
        <button type="button" className="wm-button wm-button-secondary" onClick={onClose} disabled={pending}>
          {externalShare ? "Schließen" : "Abbrechen"}
        </button>
        {externalShare && (
          <>
            <button type="button" className="wm-button wm-button-secondary" disabled={pending} onClick={() => void downloadPdf()}>
              PDF herunterladen
            </button>
            {fileSharingAvailable && (
              <button type="button" className="wm-button wm-button-primary" disabled={pending} onClick={() => void shareFile()}>
                PDF teilen
              </button>
            )}
          </>
        )}
      </div>
    </dialog>
  );
}
