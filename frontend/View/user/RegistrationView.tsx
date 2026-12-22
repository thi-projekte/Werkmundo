import { useState } from "react";
import { Link } from "react-router-dom";
import { AuthLayout } from "../shared/WerkmundoShell";
import { useAuthViewModel } from "../../ViewModel/user/useAuthViewModel";

export function RegistrationView() {
  const [acceptedPrivacy, setAcceptedPrivacy] = useState(false);
  const { error, isLoading, isSubmitting, login, register } = useAuthViewModel();

  return (
    <AuthLayout title="Registrieren" backTo="/">
      <h1 className="wm-auth-title">
        Weniger tippen.
        <span>Mehr schaffen.</span>
      </h1>
      {isLoading ? (
        <p className="wm-dashboard-feedback">Anmeldung wird geprüft …</p>
      ) : (
        <form
          className="wm-auth-actions wm-register-actions"
          onSubmit={(event) => {
            event.preventDefault();
            void register(acceptedPrivacy);
          }}
        >
          <label className="wm-consent">
            <input
              type="checkbox"
              checked={acceptedPrivacy}
              onChange={(event) => setAcceptedPrivacy(event.target.checked)}
            />
            <span>
              Ich stimme den <Link to="/datenschutz">Datenschutzbedingungen</Link> zu.
            </span>
          </label>
          {error && <p className="wm-error" role="alert">{error}</p>}
          <div className="wm-button-row">
            <button className="wm-button wm-button-primary" type="submit" disabled={isSubmitting}>
              Registrieren
            </button>
            <button
              className="wm-button wm-button-secondary"
              type="button"
              disabled={isSubmitting}
              onClick={() => void login()}
            >
              Schon ein Konto?
            </button>
          </div>
        </form>
      )}
    </AuthLayout>
  );
}
