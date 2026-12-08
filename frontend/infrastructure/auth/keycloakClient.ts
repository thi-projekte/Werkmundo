import Keycloak from "keycloak-js";

function createKeycloak(): Keycloak {
  return new Keycloak({
    url: import.meta.env.VITE_KEYCLOAK_URL ?? "",
    realm: import.meta.env.VITE_KEYCLOAK_REALM ?? "",
    clientId: import.meta.env.VITE_KEYCLOAK_CLIENT_ID ?? "",
  });
}

// `let` + `export { keycloak as default }` = Live-Binding: Wird die Instanz im Fallback
// ersetzt, sehen alle Importe (apiClient, RequireAuth, ...) automatisch die neue.
let keycloak = createKeycloak();

let initPromise: Promise<boolean> | null = null;

const BASE_INIT_OPTIONS = {
  pkceMethod: "S256",
  checkLoginIframe: false,
  scope: "openid email profile",
} as const;

// Etwas länger als messageReceiveTimeout, damit ein langsamer, aber gültiger 3rd-Party-Check
// noch durchläuft, bevor die stille Prüfung abgebrochen wird.
const SILENT_CHECK_TIMEOUT_MS = 12000;

function withTimeout<T>(promise: Promise<T>, ms: number): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const timer = window.setTimeout(() => reject(new Error(`Keycloak-Initialisierung nach ${ms} ms abgebrochen`)), ms);
    promise.then(
      (value) => { window.clearTimeout(timer); resolve(value); },
      (error: unknown) => { window.clearTimeout(timer); reject(error); },
    );
  });
}

export function isKeycloakConfigured(): boolean {
  return Boolean(
    import.meta.env.VITE_KEYCLOAK_URL &&
      import.meta.env.VITE_KEYCLOAK_REALM &&
      import.meta.env.VITE_KEYCLOAK_CLIENT_ID,
  );
}

const logoutRedirectUri = () => `${window.location.origin}/abmelden`;

export async function logoutFromKeycloak(): Promise<void> {
  if (!isKeycloakConfigured()) {
    window.location.assign(logoutRedirectUri());
    return;
  }

  await initKeycloak();
  await keycloak.logout({
    redirectUri: logoutRedirectUri(),
  });
}

export function initKeycloak(): Promise<boolean> {
  if (!isKeycloakConfigured()) {
    return Promise.resolve(false);
  }
  if (!initPromise) {
    initPromise = withTimeout(
      keycloak.init({
        ...BASE_INIT_OPTIONS,
        onLoad: "check-sso",
        // Prüft die Anmeldung in einem unsichtbaren iframe statt die ganze Seite
        // zu Keycloak umzuleiten. Die Startseite erscheint dadurch immer sofort,
        // auch wenn Keycloak die Redirect-URI ablehnt.
        silentCheckSsoRedirectUri: `${window.location.origin}/silent-check-sso.html`,
        // keycloak-js-Standard. Kürzer schlägt fehl, wenn Keycloak z. B. direkt nach einem
        // Redeploy langsam antwortet ("Timeout when waiting for 3rd party check iframe message").
        messageReceiveTimeout: 10000,
      }),
      // keycloak-js hat für die stille SSO-Prüfung selbst kein Timeout: Blockiert Keycloak
      // das iframe (z. B. "frame-ancestors 'self'" bei nicht erlaubter Redirect-URI), wartet
      // init() ewig und die App (inkl. Landing Page) wird nie gerendert.
      SILENT_CHECK_TIMEOUT_MS,
    )
      .catch((silentError: unknown) => {
        // Die stille Prüfung per iframe ist fehlgeschlagen (Keycloak langsam, Browser oder
        // Erweiterung blockiert Drittanbieter-iframes). Eine Keycloak-Instanz lässt sich nur
        // einmal initialisieren, daher neu anlegen und ohne iframe-Prüfung starten: Ein
        // Login-Rückruf in der URL wird trotzdem verarbeitet, sonst gilt der Nutzer als
        // nicht angemeldet und keycloak.login() leitet normal zu Keycloak weiter.
        console.warn("Stille Keycloak-Prüfung fehlgeschlagen, starte ohne iframe:", silentError);
        keycloak = createKeycloak();
        return keycloak.init(BASE_INIT_OPTIONS);
      })
      .catch((error: unknown) => {
        // Nicht dauerhaft im Fehlerzustand bleiben: der nächste Aufruf versucht es erneut
        // (mit frischer Instanz, die alte ist bereits initialisiert).
        keycloak = createKeycloak();
        initPromise = null;
        throw error;
      });
  }
  return initPromise;
}

export { keycloak as default };
